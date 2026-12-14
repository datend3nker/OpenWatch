package tech.mmarca.openwatch.devices.omron

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * One reading as the family keeps it: the slot as the monitor stored it, when it was taken as
 * the phone works it out, and what became of it. Kept as text in the device's state, and handed
 * to the measurement sink in the same text: the format is final once shipped.
 *
 * `1|<state>|<epoch millis, or nothing>|<zone offset, seconds>|<the slot, hex>`
 */
data class OmronReading(
    val state: State,
    /** When it was taken; null where the monitor's clock could not say. */
    val atMillis: Long?,
    /** The phone's offset from UTC at that time, or when it was read. */
    val offsetSeconds: Int,
    val slotHex: String,
) {
    /** What became of a reading. The letters are stored: do not change them. */
    enum class State(val code: Char) {
        /** Handed on to Health Connect: taken since the monitor was paired, or from before and asked for since. */
        TAKEN('N'),

        /** In the monitor's memory when it was paired: not imported unless asked for ([OmronEarlierReadings]). */
        BEFORE_PAIRING('B'),

        /** Taken since, but at no time the monitor's clock could give: kept here, written nowhere. */
        UNDATED('U'),
    }

    /** The reading itself; null only for a slot that no longer parses. */
    val record: OmronRecord? get() = runCatching { slotHex.hexToByteArray() }.getOrNull()?.let(OmronRecord::parse)

    fun encode(): String = "$VERSION|${state.code}|${atMillis ?: ""}|$offsetSeconds|$slotHex"

    companion object {
        private const val VERSION = "1"
        private const val FIELDS = 5

        /** [text] read back, or null for another version's or one that does not parse. */
        fun decode(text: String): OmronReading? {
            val fields = text.split('|')
            if (fields.size != FIELDS || fields[0] != VERSION) return null
            val state = State.entries.firstOrNull { it.code.toString() == fields[1] } ?: return null
            val at = if (fields[2].isEmpty()) null else fields[2].toLongOrNull() ?: return null
            val offset = fields[3].toIntOrNull() ?: return null
            return OmronReading(state, at, offset, fields[4]).takeIf { it.record != null }
        }

        /**
         * When a reading the monitor stamped [taken] was taken, read at [phoneNow] while the
         * monitor's own clock said [monitorNow].
         *
         * The monitor keeps a wall clock with no zone, set from the phone. Counting back from
         * its clock at the read gives the moment whatever that clock says: one that drifted, or
         * that still stands an hour off after the clocks changed, dates the reading right all
         * the same. Where its clock cannot be read, or says the reading is from after now (it
         * was set back in between), the stamp is taken as the wall clock where the phone is.
         * Null for a reading with no stamp, or one that would be from the future.
         */
        fun takenAt(taken: LocalDateTime?, monitorNow: LocalDateTime?, phoneNow: Instant, zone: ZoneId): Instant? {
            if (taken == null) return null
            val counted = monitorNow?.takeIf { !it.isBefore(taken) }?.let { phoneNow.minus(Duration.between(taken, it)) }
            val at = counted ?: taken.atZone(zone).toInstant()
            return at.takeIf { !it.isAfter(phoneNow.plus(CLOCK_TOLERANCE)) }
        }

        /** How far ahead of the phone's a stamp may be and still be believed. */
        private val CLOCK_TOLERANCE: Duration = Duration.ofMinutes(10)
    }
}
