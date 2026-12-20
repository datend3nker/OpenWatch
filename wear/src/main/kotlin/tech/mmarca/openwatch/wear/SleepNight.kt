package tech.mmarca.openwatch.wear

import tech.mmarca.openwatch.wearlink.DaySummary

/**
 * The few facts of last night the sleep detail shows, as the phone sent them:
 * the time in bed and the time actually asleep (the stages without the awake
 * ones, the same rule as the phone's), when the night began and ended, the
 * time awake, and how much of the sleep was deep and REM. Each is null where
 * the phone did not send it, and none is a score: that is OpenVitals' to compute.
 */
data class SleepNight(
    val inBedMinutes: Int?,
    val asleepMinutes: Int?,
    val awakeMinutes: Int?,
    /** Local minute of the day, 0..1439. */
    val bedtimeMinute: Int?,
    val wakeMinute: Int?,
    /** Deep and REM together, as a whole percent of the time asleep; null without stages. */
    val deepRemPercent: Int?,
    val restingBpm: Int?,
) {
    companion object {
        /** The night of [day], or null when it holds no night at all. */
        fun of(day: DaySummary?): SleepNight? {
            if (day == null || day.sleepMinutes == null) return null
            val asleep = day.sleepMinutes!!
            val deepRem = if (day.deepMinutes != null && day.remMinutes != null && asleep > 0) {
                ((day.deepMinutes!! + day.remMinutes!!) * PERCENT / asleep.toDouble()).let { Math.round(it).toInt() }.coerceIn(0, PERCENT)
            } else {
                null
            }
            return SleepNight(
                inBedMinutes = day.bedMinutes,
                asleepMinutes = asleep,
                awakeMinutes = day.awakeMinutes,
                bedtimeMinute = day.bedStartMinute,
                wakeMinute = day.bedEndMinute,
                deepRemPercent = deepRem,
                restingBpm = day.restingBpm,
            )
        }

        private const val PERCENT = 100
    }
}
