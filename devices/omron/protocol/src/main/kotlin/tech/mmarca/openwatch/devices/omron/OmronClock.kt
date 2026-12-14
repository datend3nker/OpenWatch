package tech.mmarca.openwatch.devices.omron

import java.time.DateTimeException
import java.time.LocalDateTime

/**
 * The clock record of the settings block, sixteen bytes: a flag in bit 0 of byte 4 that says a
 * host set the time, the wall-clock time in bytes 8 to 13 (year since 2000, month, day, hour,
 * minute, second), and in byte 14 the sum of the fourteen bytes before it. The monitor keeps
 * no zone: what a host writes is the wall clock where the phone is.
 */
public object OmronClock {
    public const val SIZE: Int = 16
    private const val FLAG_AT = 4
    private const val TIME_AT = 8
    private const val CHECKSUM_AT = SIZE - 2

    /** The time [record] holds, or null where it holds no date. */
    public fun time(record: ByteArray): LocalDateTime? {
        if (record.size < SIZE) return null
        fun u(index: Int) = record[TIME_AT + index].toInt() and 0xFF
        return try {
            LocalDateTime.of(2000 + u(0), u(1), u(2), u(3), u(4), minOf(u(5), 59))
        } catch (_: DateTimeException) {
            null
        }
    }

    /**
     * [record], as read from the monitor, set to [now]: its flag, the time, the checksum. Null
     * for a short record or a year the record cannot hold.
     */
    public fun stamped(record: ByteArray, now: LocalDateTime): ByteArray? {
        if (record.size < SIZE || now.year !in 2000..2255) return null
        val stamped = record.copyOf(SIZE)
        stamped[FLAG_AT] = (stamped[FLAG_AT].toInt() or 1).toByte()
        intArrayOf(now.year - 2000, now.monthValue, now.dayOfMonth, now.hour, now.minute, now.second)
            .forEachIndexed { index, value -> stamped[TIME_AT + index] = value.toByte() }
        stamped[CHECKSUM_AT] = stamped.take(CHECKSUM_AT).sumOf { it.toInt() and 0xFF }.toByte()
        return stamped
    }
}
