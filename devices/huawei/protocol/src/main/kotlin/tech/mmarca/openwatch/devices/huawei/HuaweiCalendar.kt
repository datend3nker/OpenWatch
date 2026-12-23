package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer

/** One occurrence of a calendar event as the band lists it: by event and start, so a repeat is its own entry. */
public data class HuaweiCalendarEvent(
    val eventId: Long,
    val beginMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    val title: String,
    val location: String = "",
    val description: String = "",
    val calendarId: String = "0",
    val calendarName: String = "",
    val calendarColor: Int = 0,
) {
    internal val key: Pair<Long, Long> get() = eventId to beginMillis
}

/** What the band's calendar app asks of the phone: whether to send all or what changed, its version of the list, how many and how far. */
public class HuaweiCalendarAsk(public val mode: Int, public val major: String, public val minor: Int, public val count: Int, public val days: Int)

/**
 * The band's calendar app ([PACKAGE]), reached over P2P: the phone says it has events, the app
 * asks for them (all, or what changed since its version), and the phone sends them as a file
 * over the upload service: a flag (all or changes) and the events in JSON batches of ten. A
 * band whose calendar is another app's ([EXTERNAL_BIT]) is sent nothing.
 *
 * Keeps what it last sent, so the next sync on the same link sends only the changes.
 */
public class HuaweiCalendarSync(private val link: HuaweiLink, private val capabilities: HuaweiCapabilities, private val phoneId: String) {

    private val p2p = HuaweiP2P(link)
    private var sent: List<HuaweiCalendarEvent>? = null

    public val available: Boolean get() = availableOn(capabilities)

    /**
     * Offers the band [events] (read for as many days as it asks); returns whether a file went.
     * [onFile] sends the file the band asked for, over the upload service.
     */
    public suspend fun sync(events: (days: Int) -> List<HuaweiCalendarEvent>, onFile: suspend (HuaweiUploadFile) -> Unit): Boolean {
        if (!available || p2p.ping(PACKAGE) != HuaweiP2P.LISTENING) return false
        var sentFile = false
        // A first sync on a link clears a list the band kept from before, then sends it whole: the band asks twice.
        repeat(ROUNDS) {
            val ask = p2p.request(MODULE, PACKAGE, LOCAL_FINGERPRINT, FINGERPRINT, command(SYNC))?.let(::parseAsk) ?: return sentFile
            if (ask.mode == MODE_RESET) say(RESET_TAKEN)
            if (ask.mode != MODE_CHANGES && ask.mode != MODE_RESET) return sentFile
            val file = plan(ask, events(ask.days))
            if (file == null) {
                say(NOTHING_TO_SEND)
                return sentFile
            }
            onFile(file)
            sentFile = true
            if (sent != null) return true
        }
        return sentFile
    }

    /** Tells the band its calendar is not sent, where the wearer turned it off. */
    public suspend fun refuse() {
        if (available && p2p.ping(PACKAGE) == HuaweiP2P.LISTENING) say(SYNC_OFF)
    }

    private suspend fun say(code: Int) {
        p2p.send(MODULE, PACKAGE, LOCAL_FINGERPRINT, FINGERPRINT, command(code))
    }

    /** The file that answers [ask] with [now]'s events, or null where nothing is to be sent. */
    internal fun plan(ask: HuaweiCalendarAsk, now: List<HuaweiCalendarEvent>): HuaweiUploadFile? {
        val major = ask.major.ifEmpty { phoneId }
        val last = sent
        val limited = now.take(ask.count.coerceAtLeast(0))
        val entries: List<Map<String, Any?>>
        val full: Boolean
        when {
            // The band holds a list from before this link: it is cleared first, and asks again.
            last == null && ask.minor != 0 -> {
                entries = emptyList()
                full = true
            }
            ask.major.isEmpty() || last == null || ask.minor == 0 -> {
                if (limited.isEmpty() && ask.minor == 0 && ask.major.isNotEmpty()) return null
                entries = limited.map { it.entry(ADD) }
                full = true
                sent = limited
            }
            else -> {
                entries = changes(last, limited)
                if (entries.isEmpty()) return null
                full = false
                sent = limited
            }
        }
        val minor = if (entries.isEmpty()) 0 else ask.minor
        return HuaweiUploadFile(
            name = "calendar_data_${System.currentTimeMillis()}.json",
            type = HuaweiFileUpload.FIRMWARE_OR_DATA,
            bytes = content(major, minor, entries, full),
            target = HuaweiUploadTarget(MODULE, PACKAGE, LOCAL_FINGERPRINT, FINGERPRINT),
        )
    }

    public companion object {
        public const val MODULE: String = "hw.unitedevice.calendarapp"
        public const val PACKAGE: String = "in.huawei.calendar"
        private const val FINGERPRINT = "SystemApp"
        private const val LOCAL_FINGERPRINT = "UniteDeviceManagement"

        public const val CALENDAR_BIT: Int = 171
        public const val EXTERNAL_BIT: Int = 184

        /** Whether a band with [capabilities] has a calendar app the phone fills. */
        public fun availableOn(capabilities: HuaweiCapabilities): Boolean =
            capabilities.supports(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND) && capabilities.expands(CALENDAR_BIT) && !capabilities.expands(EXTERNAL_BIT)

        private const val ROUNDS = 2
        private const val SYNC = 1
        private const val RESET_TAKEN = 3
        private const val NOTHING_TO_SEND = 4
        private const val SYNC_OFF = 7
        private const val MODE_CHANGES = 2
        private const val MODE_RESET = 3
        private const val ADD = 1
        private const val DELETE = 2
        private const val UPDATE = 3
        private const val BATCH = 10
        private const val ASK = 1

        private const val TITLE_BYTES = 500
        private const val DESCRIPTION_BYTES = 512
        private const val LOCATION_BYTES = 256
        private const val NAME_BYTES = 64

        /** A command to the band's calendar app: the command, two fixed bytes, its argument. */
        internal fun command(argument: Int): ByteArray = byteArrayOf(SYNC.toByte(), 1, 1, argument.toByte())

        internal fun parseAsk(data: ByteArray): HuaweiCalendarAsk? {
            if (data.isEmpty() || data[0].toInt() != ASK) return null
            val body = HuaweiTlv.parse(data, 1)
            return HuaweiCalendarAsk(
                mode = body.byte(0x01) ?: return null,
                major = body.string(0x02)?.trim() ?: return null,
                minor = body.int(0x03) ?: return null,
                count = body.int(0x04) ?: return null,
                days = body.int(0x05) ?: DEFAULT_DAYS,
            )
        }

        private const val DEFAULT_DAYS = 7

        /** What changed from [before] to [now]: changed events, new ones, and removed ones, as the band takes them. */
        internal fun changes(before: List<HuaweiCalendarEvent>, now: List<HuaweiCalendarEvent>): List<Map<String, Any?>> {
            val earlier = before.associateBy { it.key }.toMutableMap()
            val updated = ArrayList<Map<String, Any?>>()
            val added = ArrayList<Map<String, Any?>>()
            for (event in now) {
                val previous = earlier.remove(event.key)
                when {
                    previous == null -> added += event.entry(ADD)
                    previous != event -> updated += event.entry(UPDATE)
                }
            }
            return updated + added + earlier.values.map { it.removed() }
        }

        /** The file: the flag (0 all, 1 changes), then each batch of ten entries as its length and its JSON. */
        internal fun content(major: String, minor: Int, entries: List<Map<String, Any?>>, full: Boolean): ByteArray {
            val batches = if (entries.isEmpty()) {
                listOf(HuaweiJson.write(mapOf("major" to major, "minor" to minor, "scheduleList" to emptyList<Any>())))
            } else {
                var counted = 0
                entries.chunked(BATCH).mapIndexed { index, batch ->
                    // As the vendor's app counts it.
                    counted += batch.size * (index + 1)
                    HuaweiJson.write(mapOf("major" to major, "minor" to counted, "scheduleList" to batch))
                }
            }.map { it.toByteArray(Charsets.UTF_8) }
            val out = ByteBuffer.allocate(Int.SIZE_BYTES + batches.sumOf { Int.SIZE_BYTES + it.size })
            out.putInt(if (full) 0 else 1)
            for (batch in batches) out.putInt(batch.size).put(batch)
            return out.array()
        }

        private fun HuaweiCalendarEvent.entry(operation: Int): Map<String, Any?> {
            // An all-day event is the band's local midnight to midnight: its UTC times read as local ones.
            val shift = if (allDay) java.util.TimeZone.getDefault().getOffset(beginMillis).toLong() else 0L
            return linkedMapOf(
                "account_name" to "",
                "account_type" to "",
                "all_day" to if (allDay) 1 else 0,
                "calendar_color" to calendarColor,
                "calendar_displayName" to cut(calendarName, NAME_BYTES),
                "calendar_id" to calendarId,
                "description" to cut(description, DESCRIPTION_BYTES),
                "dtend" to endMillis - shift,
                "dtstart" to beginMillis - shift,
                "event_id" to eventId.toString(),
                "event_location" to cut(location, LOCATION_BYTES),
                "event_uuid" to "${eventId}_$beginMillis",
                "has_alarm" to 0,
                "minutes" to "",
                "operation" to operation,
                "rrule" to "",
                "state" to -1,
                "title" to cut(title, TITLE_BYTES),
            )
        }

        private fun HuaweiCalendarEvent.removed(): Map<String, Any?> = linkedMapOf(
            "account_name" to "", "account_type" to "", "all_day" to 0, "calendar_color" to 0, "calendar_displayName" to "",
            "calendar_id" to "", "description" to "", "dtend" to 0, "dtstart" to 0, "event_id" to eventId.toString(),
            "event_location" to "", "event_uuid" to "${eventId}_$beginMillis", "has_alarm" to 0, "minutes" to "",
            "operation" to DELETE, "rrule" to "", "state" to 0, "title" to "",
        )

        /** [text] cut to at most [bytes] UTF-8 bytes, never inside a character, the cut marked. */
        internal fun cut(text: String, bytes: Int): String {
            if (text.toByteArray(Charsets.UTF_8).size <= bytes) return text
            val out = StringBuilder()
            var used = 0
            var at = 0
            while (at < text.length) {
                val codePoint = text.codePointAt(at)
                val size = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
                if (used + size > bytes - ELLIPSIS_BYTES) break
                out.appendCodePoint(codePoint)
                used += size
                at += Character.charCount(codePoint)
            }
            return out.append("...").toString()
        }

        private const val ELLIPSIS_BYTES = 3
    }
}
