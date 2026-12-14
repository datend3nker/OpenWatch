package tech.mmarca.openwatch.devices.omron

import java.time.DateTimeException
import java.time.LocalDateTime

/**
 * One stored reading, as the monitor lays it out in a slot of its memory (little-endian):
 *
 * - byte 0: the systolic pressure less 25 mmHg; over 0xE1, the slot is empty.
 * - byte 1: the diastolic pressure, mmHg. Byte 2: the pulse, beats per minute.
 * - byte 3, low six bits: the year since 2000.
 * - bytes 4-5: the hour (5 bits), the day (5), the month (4), then one bit each for an
 *   irregular pulse and for movement during the measurement.
 * - bytes 6-7: the second (6 bits), the minute (6), then bit 12 for a cuff wrapped too loosely.
 * - bytes 10-11: the reading's number, which counts up with every measurement.
 *
 * The time is the monitor's wall clock, with no zone; [time] is null where its fields are not
 * a date, and where the second is 63. That is how a monitor stamps a reading it took while its
 * clock was not set: an X2+ Connect gave both readings it took so the same stamp, 2024-01-01
 * 00:00 and 63 seconds, which read by its other fields would be a date like any other.
 */
public data class OmronRecord(
    val systolicMmHg: Int,
    val diastolicMmHg: Int,
    val pulseBpm: Int,
    val time: LocalDateTime?,
    val number: Int,
    val irregularPulse: Boolean,
    val bodyMovement: Boolean,
    val cuffLoose: Boolean,
) {
    public companion object {
        private const val MIN_SIZE = 12
        private const val EMPTY_ABOVE = 0xE1
        private const val SYSTOLIC_BIAS = 25

        /** The second of a stamp that is no time: every bit of the field set. */
        private const val NO_TIME_SECOND = 0x3F

        /** The reading in [slot], or null for an empty or a short one. */
        public fun parse(slot: ByteArray): OmronRecord? {
            if (slot.size < MIN_SIZE) return null
            fun u(index: Int) = slot[index].toInt() and 0xFF
            if (u(0) > EMPTY_ABOVE) return null
            val date = u(4) or (u(5) shl 8)
            val clock = u(6) or (u(7) shl 8)
            // A slot the monitor cleared without filling it with 0xFF.
            if (u(1) == 0 && u(2) == 0 && u(3) and 0x3F == 0 && date == 0 && clock == 0) return null
            val time = if (clock and 0x3F == NO_TIME_SECOND) {
                null
            } else {
                try {
                    LocalDateTime.of(
                        2000 + (u(3) and 0x3F),
                        (date shr 10) and 0x0F,
                        (date shr 5) and 0x1F,
                        date and 0x1F,
                        minOf((clock shr 6) and 0x3F, 59),
                        minOf(clock and 0x3F, 59),
                    )
                } catch (_: DateTimeException) {
                    null
                }
            }
            return OmronRecord(
                systolicMmHg = u(0) + SYSTOLIC_BIAS,
                diastolicMmHg = u(1),
                pulseBpm = u(2),
                time = time,
                number = u(10) or (u(11) shl 8),
                irregularPulse = (date shr 14) and 1 == 1,
                bodyMovement = (date shr 15) and 1 == 1,
                cuffLoose = (clock shr 12) and 1 == 1,
            )
        }

        /**
         * Whether reading number [number] was taken after reading [baseline]: the numbers are
         * sixteen bits and wrap, so "after" is the nearer way round.
         */
        public fun isAfter(number: Int, baseline: Int): Boolean = ((number - baseline) and 0xFFFF) in 1..0x7FFF
    }
}
