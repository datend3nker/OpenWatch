package tech.mmarca.openwatch.devices.huawei

import java.time.DayOfWeek

/**
 * One of a band's alarms: its slot ([index], from 1), whether it is on, its time, the days it
 * repeats on (none: it rings once), and its name as the band shows it.
 */
public data class HuaweiAlarm(
    val index: Int,
    val enabled: Boolean,
    val hour: Int,
    val minute: Int,
    val days: Set<DayOfWeek> = emptySet(),
    val name: String = "",
)

/** A band's smart alarm: it rings in light sleep up to [windowMinutes] before its time. */
public data class HuaweiSmartAlarm(
    val enabled: Boolean,
    val hour: Int,
    val minute: Int,
    val days: Set<DayOfWeek> = emptySet(),
    val windowMinutes: Int = DEFAULT_WINDOW,
) {
    public companion object {
        public const val DEFAULT_WINDOW: Int = 5
    }
}

/**
 * Service 8, the band's alarms: up to [slots] event alarms ([slotsFor]), read and replaced as a
 * whole, and on bands that have one, a single smart alarm. A band that cannot list its alarms
 * ([canRead] false) is only written to.
 */
public class HuaweiAlarms(
    private val link: HuaweiLink,
    private val capabilities: HuaweiCapabilities,
    public val slots: Int = SLOTS,
) {

    public val canWrite: Boolean get() = capabilities.supports(SERVICE, EVENT_ALARMS)
    public val canRead: Boolean get() = capabilities.supports(SERVICE, EVENT_LIST)
    public val hasSmart: Boolean get() = capabilities.supports(SERVICE, SMART_ALARM)

    /** The band's event alarms, by slot. */
    public suspend fun read(): List<HuaweiAlarm> {
        if (!canRead) return emptyList()
        return parseList(link.request(SERVICE, EVENT_LIST, huaweiTlv { empty(0x01) }).tlv())
    }

    /** The band's smart alarm, or null where it has none set (or none at all). */
    public suspend fun readSmart(): HuaweiSmartAlarm? {
        if (!capabilities.supports(SERVICE, SMART_LIST)) return null
        return parseSmart(link.request(SERVICE, SMART_LIST, huaweiTlv { empty(0x01) }).tlv())
    }

    /** Replaces every event alarm on the band with [alarms]. */
    public suspend fun write(alarms: List<HuaweiAlarm>) {
        link.request(SERVICE, EVENT_ALARMS, eventBody(alarms, slots))
    }

    public suspend fun writeSmart(alarm: HuaweiSmartAlarm) {
        if (!hasSmart) return
        link.request(SERVICE, SMART_ALARM, smartBody(alarm))
    }

    public companion object {
        public const val SERVICE: Int = 0x08
        public const val EVENT_ALARMS: Int = 0x01
        public const val SMART_ALARM: Int = 0x02
        public const val EVENT_LIST: Int = 0x03
        public const val SMART_LIST: Int = 0x04

        /** How many event alarms a band keeps where nothing says otherwise. */
        public const val SLOTS: Int = 5

        /**
         * How many event alarms the band of [model] (its code, as `Candy-B19FB`) and [bluetoothName]
         * keeps. A band does not say: the Huawei app knows it by model. It sent a Band 11 forty slots
         * in a capture (2026-12-20), a Band 10 owner counts ten; five for the rest.
         */
        public fun slotsFor(model: String?, bluetoothName: String?): Int = when {
            model?.startsWith("Candy-", ignoreCase = true) == true || bluetoothName?.contains("HUAWEI Band 11", ignoreCase = true) == true -> BAND_11_SLOTS
            bluetoothName?.contains("HUAWEI Band 10", ignoreCase = true) == true -> BAND_10_SLOTS
            else -> SLOTS
        }

        private const val BAND_11_SLOTS = 40
        private const val BAND_10_SLOTS = 10

        /** The days as the band's bits: Monday the lowest. */
        public fun dayBits(days: Set<DayOfWeek>): Int = days.fold(0) { bits, day -> bits or (1 shl (day.value - 1)) }

        public fun days(bits: Int): Set<DayOfWeek> = DayOfWeek.entries.filter { bits and (1 shl (it.value - 1)) != 0 }.toSet()

        /** All the event alarms in one message, at most [slots]; none is sent as an empty first slot, which clears them. */
        public fun eventBody(alarms: List<HuaweiAlarm>, slots: Int = SLOTS): HuaweiTlv = huaweiTlv {
            child(0x81) {
                if (alarms.isEmpty()) child(0x82) { byte(0x03, 1) }
                for (alarm in alarms.take(slots)) {
                    child(0x82) {
                        byte(0x03, alarm.index)
                        bool(0x04, alarm.enabled)
                        short(0x05, time(alarm.hour, alarm.minute))
                        byte(0x06, dayBits(alarm.days))
                        string(0x07, alarm.name)
                    }
                }
            }
        }

        public fun smartBody(alarm: HuaweiSmartAlarm): HuaweiTlv = huaweiTlv {
            child(0x81) {
                child(0x82) {
                    byte(0x03, 1)
                    bool(0x04, alarm.enabled)
                    short(0x05, time(alarm.hour, alarm.minute))
                    byte(0x06, dayBits(alarm.days))
                    byte(0x07, alarm.windowMinutes)
                }
            }
        }

        public fun parseList(body: HuaweiTlv): List<HuaweiAlarm> =
            body.child(0x81)?.children(0x82).orEmpty().mapNotNull { entry ->
                val index = entry.byte(0x03) ?: return@mapNotNull null
                val time = entry.int(0x05) ?: 0
                HuaweiAlarm(
                    index = index,
                    enabled = entry.bool(0x04) ?: false,
                    hour = (time shr 8) and 0xFF,
                    minute = time and 0xFF,
                    days = days(entry.byte(0x06) ?: 0),
                    name = entry.string(0x07).orEmpty(),
                )
            }.sortedBy { it.index }

        public fun parseSmart(body: HuaweiTlv): HuaweiSmartAlarm? {
            val entry = body.child(0x81)?.child(0x82) ?: return null
            val time = entry.int(0x05) ?: 0
            return HuaweiSmartAlarm(
                enabled = entry.bool(0x04) ?: false,
                hour = (time shr 8) and 0xFF,
                minute = time and 0xFF,
                days = days(entry.byte(0x06) ?: 0),
                windowMinutes = entry.byte(0x07) ?: HuaweiSmartAlarm.DEFAULT_WINDOW,
            )
        }

        private fun time(hour: Int, minute: Int): Int = (hour shl 8) or (minute and 0xFF)
    }
}
