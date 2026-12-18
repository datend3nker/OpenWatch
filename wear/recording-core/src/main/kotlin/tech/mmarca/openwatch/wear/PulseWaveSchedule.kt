package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.ZoneId

/**
 * When the pulse-wave log takes a window (`PulseWaveRecorder`): one short window of raw PPG every
 * [INTERVAL_MILLIS] between [DAY_START_HOUR] and [DAY_END_HOUR] local time, at most [MAX_WINDOWS_PER_DAY]
 * a day, and only while the arm is still ([Stillness]). Pure.
 *
 * The numbers are judgement, not fitted: 30 seconds hold about 30 beats, the median of which is what
 * the features rest on; every 15 minutes gives dozens of windows a day to pair with a cuff reading
 * without the sensor's light running more than a few minutes in all.
 */
object PulseWaveSchedule {

    /** The window's length, from the first sample to the last. */
    const val WINDOW_MILLIS = 30_000L

    /** The least time between two starts, a window that gave nothing included. */
    const val INTERVAL_MILLIS = 15L * 60 * 1000

    /** The day's first hour (local) a window may start in. */
    const val DAY_START_HOUR = 8

    /** The first hour (local) it may not: the last window starts before 21:00. */
    const val DAY_END_HOUR = 21

    /** Attempts a day, kept or not; a 13-hour day at one every 15 minutes is 52. */
    const val MAX_WINDOWS_PER_DAY = 40

    /** Whether a window may start at [nowMillis]: in the day, past the interval, under the day's cap. */
    fun mayStart(nowMillis: Long, zone: ZoneId, lastStartMillis: Long?, startsToday: Int): Boolean {
        if (startsToday >= MAX_WINDOWS_PER_DAY) return false
        if (lastStartMillis != null && nowMillis - lastStartMillis < INTERVAL_MILLIS) return false
        val hour = Instant.ofEpochMilli(nowMillis).atZone(zone).hour
        return hour in DAY_START_HOUR until DAY_END_HOUR
    }

    /** The start of the local day [nowMillis] is in. */
    fun dayStartMillis(nowMillis: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    /**
     * The window's motion, m/s²: the median spread of the accelerometer's magnitude over [Stillness.BLOCK_MILLIS]
     * blocks, null with no block of enough readings to judge. [Stillness.moved] decides whether it was still.
     */
    fun motionLevel(timesMillis: LongArray, magnitudes: DoubleArray): Double? {
        if (timesMillis.isEmpty() || timesMillis.size != magnitudes.size) return null
        val start = timesMillis.first()
        val spreads = magnitudes.indices.groupBy { (timesMillis[it] - start) / Stillness.BLOCK_MILLIS }.values
            .filter { it.size >= MIN_BLOCK_READINGS }
            .map { block -> Stillness.spread(block.map { magnitudes[it] }) }
            .sorted()
        if (spreads.isEmpty()) return null
        return spreads[spreads.size / 2]
    }

    private const val MIN_BLOCK_READINGS = 10
}
