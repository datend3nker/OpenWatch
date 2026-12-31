package tech.mmarca.openwatch.wearlink

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import tech.mmarca.healthcalculations.insights.EstimatedStage
import tech.mmarca.healthcalculations.insights.SleepStageEstimator
import tech.mmarca.healthcalculations.insights.WearNight

/**
 * The night that ended on a day, from the watch's own minutes, as the figures a
 * `PUT_DAY` carries: what the watch shows until the phone sends its own. The
 * night and the resting heart rate are [WearNight]'s, which the phone writes to
 * Health Connect too, and the stages are counted as the phone counts a record's.
 */
object WatchNightSummary {

    /** Null when [rows] hold no sleep for the night that ended on [date]. */
    fun of(rows: List<WearLinkProtocol.SleepMinute>, date: LocalDate, zone: ZoneId): DaySummary? {
        val minutes = rows.map(SleepMinuteMapping::toDomain)
        // The phone's choice too: the offset of the night's last minute, should the clocks change in it.
        val offset = minutes.lastOrNull { SleepStageEstimator.nightDateOf(it.time, it.zoneOffset) == date }?.zoneOffset ?: return null
        val night = WearNight.estimate(minutes, date, offset) ?: return null
        val session = night.session
        val byStage = HashMap<EstimatedStage, Long>()
        for (span in session.stages) {
            val start = maxOf(span.start, session.onset)
            val end = minOf(span.end, session.end)
            if (start < end) byStage.merge(span.stage, Duration.between(start, end).toMinutes(), Long::plus)
        }
        fun stage(stage: EstimatedStage) = byStage[stage]?.toInt()?.coerceIn(0, WearLinkDaily.MAX_MINUTES)
        val asleep = byStage.filterKeys { it != EstimatedStage.AWAKE && it != EstimatedStage.UNKNOWN }.values.sum().toInt()
        if (asleep <= 0) return null
        fun minuteOfDay(at: Instant) = at.atZone(zone).toLocalTime().toSecondOfDay() / 60
        return DaySummary(
            epochDay = date.toEpochDay(),
            sleepMinutes = asleep.coerceAtMost(WearLinkDaily.MAX_MINUTES),
            awakeMinutes = stage(EstimatedStage.AWAKE),
            remMinutes = stage(EstimatedStage.REM),
            lightMinutes = stage(EstimatedStage.LIGHT),
            deepMinutes = stage(EstimatedStage.DEEP),
            restingBpm = WearNight.restingHeartRate(minutes, night)?.coerceIn(0, WearLinkProtocol.MAX_BPM),
            bedMinutes = Duration.between(session.onset, session.end).toMinutes().toInt().coerceIn(0, WearLinkDaily.MAX_MINUTES),
            bedStartMinute = minuteOfDay(session.onset),
            bedEndMinute = minuteOfDay(session.end),
        )
    }

    /**
     * [phone] with what it lacks of the night filled from [own]: the phone's
     * night stands whole, the two are never mixed, and the resting heart rate
     * the same way.
     */
    fun fill(phone: DaySummary?, own: DaySummary?): DaySummary? {
        if (phone == null || own == null) return phone ?: own
        val resting = phone.copy(restingBpm = phone.restingBpm ?: own.restingBpm)
        if (phone.sleepMinutes != null) return resting
        return resting.copy(
            sleepMinutes = own.sleepMinutes,
            awakeMinutes = own.awakeMinutes,
            remMinutes = own.remMinutes,
            lightMinutes = own.lightMinutes,
            deepMinutes = own.deepMinutes,
            bedMinutes = own.bedMinutes,
            bedStartMinute = own.bedStartMinute,
            bedEndMinute = own.bedEndMinute,
        )
    }
}
