package tech.mmarca.openwatch.devices.huawei

import java.time.ZoneOffset

/** What a band is: its model and the software on it. Its serial number is asked for by nobody. */
public class HuaweiBandInfo(
    /** The model's code, as `Candy-B19FB` for a Band 11. */
    public val model: String,
    public val softwareVersion: String,
    public val hardwareVersion: String?,
    /** The model's short name, as `CDY-B19`. */
    public val name: String?,
)

/**
 * The band answered a question with a refusal ([code]) instead of its answer. A band refuses
 * everything (100004) once it has revoked a session ([HuaweiLink.REVOKED]).
 */
public class HuaweiRefusedException(public val code: Int) : HuaweiProtocolException("the band refused ($code)")

/** A band's battery: its level in percent when it says one, and whether it is charging when it says. */
public class HuaweiBattery(public val percent: Int?, public val charging: Boolean?)

/**
 * Service 1 once a session is open: what the band is, its clock, its battery, and what it can
 * do. (The same service's handshake is [HuaweiHandshake]'s.)
 */
public class HuaweiDeviceConfig(private val link: HuaweiLink) {

    public suspend fun bandInfo(): HuaweiBandInfo {
        val answer = answered(link.request(SERVICE, PRODUCT_INFO, huaweiTlv { for (tag in PRODUCT_TAGS) empty(tag) }).tlv())
        return HuaweiBandInfo(
            model = answer.string(0x0A)?.trim() ?: throw HuaweiProtocolException("the band did not name its model"),
            softwareVersion = answer.string(0x07)?.trim() ?: throw HuaweiProtocolException("the band did not name its software"),
            hardwareVersion = answer.string(0x03)?.trim()?.takeIf { it.isNotEmpty() },
            name = answer.string(0x11)?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * Sets the band's clock to [epochSeconds] in a zone [offset] from UTC, and returns the time
     * the band then says it has.
     */
    public suspend fun setClock(epochSeconds: Long, offset: ZoneOffset): Long? {
        val answer = answered(link.request(SERVICE, TIME, timeBody(epochSeconds, offset)).tlv())
        return answer.long(0x01)
    }

    public suspend fun battery(): HuaweiBattery = battery(answered(link.request(SERVICE, BATTERY, huaweiTlv { empty(0x01) }).tlv()))

    /** [answer], unless it is a refusal: a status code other than "done" and nothing else. */
    private fun answered(answer: HuaweiTlv): HuaweiTlv {
        val code = answer.int(STATUS) ?: return answer
        if (code != DONE && answer.entries.size == 1) throw HuaweiRefusedException(code)
        return answer
    }

    /**
     * Asks the band what it can do: its services, then the commands of each it has, then the
     * newer abilities and the file service's bits where it has those commands.
     */
    public suspend fun capabilities(): HuaweiCapabilities {
        val asked = HuaweiCommandTable.SERVICES
        val flags = link.request(SERVICE, SERVICES, huaweiTlv { bytes(0x01, asked.bytes()) }).tlv().bytes(0x02) ?: ByteArray(0)
        val services = listOf(SERVICE) + asked.filterIndexed { index, _ -> flags.getOrNull(index)?.toInt() == 1 }
        val commands = LinkedHashMap<Int, Set<Int>>()
        for (batch in batches(services, maxCommandsBody(link.sliceSize))) {
            val answer = link.request(
                SERVICE,
                COMMANDS,
                huaweiTlv {
                    child(0x81) {
                        for (service in batch) {
                            byte(0x02, service)
                            bytes(0x03, HuaweiCommandTable.COMMANDS.getValue(service).bytes())
                        }
                    }
                },
            ).tlv()
            commands += readCommands(answer)
        }
        val known = HuaweiCapabilities(commands, ByteArray(0), 0)
        val expand = if (known.supports(SERVICE, EXPAND)) {
            link.request(SERVICE, EXPAND, huaweiTlv { empty(0x01) }).tlv().bytes(0x01) ?: ByteArray(0)
        } else {
            ByteArray(0)
        }
        val fileBits = if (known.supports(SERVICE, SETTING_RELATED)) {
            link.request(SERVICE, SETTING_RELATED, huaweiTlv { for (tag in 1..6) empty(tag) }).tlv().byte(0x02) ?: 0
        } else {
            0
        }
        return HuaweiCapabilities(commands, expand, fileBits)
    }

    public companion object {
        public const val SERVICE: Int = 0x01
        public const val SERVICES: Int = 0x02
        public const val COMMANDS: Int = 0x03
        public const val TIME: Int = 0x05
        public const val PRODUCT_INFO: Int = 0x07
        public const val BATTERY: Int = 0x08

        /** The battery's level as the band sends it unasked when it changes. */
        public const val BATTERY_CHANGED: Int = 0x27
        public const val SETTING_RELATED: Int = 0x31
        public const val EXPAND: Int = 0x37

        private const val STATUS = 0x7F
        private const val DONE = 100_000

        private val PRODUCT_TAGS = listOf(0x01, 0x02, 0x07, 0x09, 0x0A, 0x11, 0x12, 0x16, 0x1A, 0x1D, 0x1E, 0x1F, 0x20, 0x21, 0x22, 0x23)

        /** A battery answer, or the same values sent unasked. */
        public fun battery(body: HuaweiTlv): HuaweiBattery = HuaweiBattery(
            percent = body.byte(0x01)?.takeIf { it in 0..100 },
            charging = body.byte(0x03)?.let { it == 1 },
        )

        /**
         * The time as the band takes it: the seconds since 1970, then the zone as two bytes,
         * its hours (with 128 added when it is west of UTC) and its minutes.
         */
        internal fun timeBody(epochSeconds: Long, offset: ZoneOffset): HuaweiTlv {
            val seconds = offset.totalSeconds
            val hours = kotlin.math.abs(seconds) / 3600
            val minutes = kotlin.math.abs(seconds) / 60 % 60
            return huaweiTlv {
                int(0x01, epochSeconds.toInt())
                bytes(0x02, byteArrayOf((if (seconds < 0) hours + 128 else hours).toByte(), minutes.toByte()))
            }
        }

        /** The most a question about commands may hold for a band whose frames hold [sliceSize] bytes. */
        internal fun maxCommandsBody(sliceSize: Int): Int {
            val room = sliceSize - 32
            return room - room % 16 - 4
        }

        /** [services] in as few questions as fit [maxBody], each service's commands kept whole. */
        internal fun batches(services: List<Int>, maxBody: Int): List<List<Int>> {
            val batches = ArrayList<List<Int>>()
            var batch = ArrayList<Int>()
            var size = 0
            for (service in services) {
                val commands = HuaweiCommandTable.COMMANDS[service] ?: continue
                val cost = commands.size + 5
                if (batch.isNotEmpty() && size + cost > maxBody) {
                    batches += batch
                    batch = ArrayList()
                    size = 0
                }
                batch += service
                size += cost
            }
            if (batch.isNotEmpty()) batches += batch
            return batches
        }

        /** Each service's commands the band flagged, read against the question's own lists. */
        internal fun readCommands(answer: HuaweiTlv): Map<Int, Set<Int>> {
            val read = LinkedHashMap<Int, Set<Int>>()
            var service: Int? = null
            for (entry in answer.child(0x81)?.entries ?: emptyList()) {
                when (entry.tag) {
                    0x02 -> service = entry.value.firstOrNull()?.let { it.toInt() and 0xFF }
                    0x04 -> {
                        val named = service ?: throw HuaweiProtocolException("commands without their service")
                        val asked = HuaweiCommandTable.COMMANDS[named] ?: emptyList()
                        read[named] = asked.filterIndexed { index, _ -> entry.value.getOrNull(index)?.toInt() == 1 }.toSet()
                    }
                }
            }
            return read
        }

        private fun List<Int>.bytes(): ByteArray = ByteArray(size) { this[it].toByte() }
    }
}
