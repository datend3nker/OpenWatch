package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import tech.mmarca.openwatch.devices.core.SharedSleepNight
import tech.mmarca.openwatch.healthconnect.DayTotals
import tech.mmarca.openwatch.wearlink.DaySummary
import tech.mmarca.openwatch.wearlink.WearLinkDaily
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * The phone's figures per local day that the watch shows on its screens
 * (`PUT_DAY`): the longest night that ended on the day, with its stages, the
 * day's latest resting heart rate, the active energy and distance Health
 * Connect holds for it, and the skin temperature of the night that ended on
 * it against the baseline the phone writes its records with
 * ([WearOsSkinTemperatureImport.baseline]). Pure, so it is testable without a device.
 */
internal object WearOsDaySummaries {

    private val AWAKE_STAGES = WearOsSkinTemperatureImport.AWAKE_STAGES

    fun summaries(
        days: List<LocalDate>,
        zone: ZoneId,
        sleep: List<SleepSessionRecord>,
        resting: List<RestingHeartRateRecord>,
        totals: Map<LocalDate, DayTotals>,
        skinNights: List<WearOsSkinTemperatureImport.NightMedian> = emptyList(),
        sharedNights: Map<Long, SharedSleepNight> = emptyMap(),
        /** The energy the phone wrote, read from the store the totals are; null when not read. */
        held: HeldEnergy? = null,
        /** Each day's cardio load from Health Connect ([WearOsCardioLoad]). */
        cardioLoads: Map<LocalDate, Int> = emptyMap(),
    ): List<DaySummary> = days.map { date ->
        // The night a connected app resolved (its source, merging and window) wins over the pick from Health Connect.
        val shared = sharedNights[date.toEpochDay()]
        val night = sleep.filter { it.endTime.atZone(zone).toLocalDate() == date }
            .maxByOrNull { Duration.between(it.startTime, it.endTime) }
        val restingBpm = resting.filter { it.time.atZone(zone).toLocalDate() == date }.maxByOrNull { it.time }?.beatsPerMinute
        val dayTotals = totals[date]
        val stages = night?.let(::stageMinutes)
        // A skin night is named by the evening it began, so the day's is the one before.
        val skinNight = date.minusDays(1)
        val skinMedian = skinNights.firstOrNull { it.night == skinNight }?.celsius
        val skinBaseline = skinMedian?.let { WearOsSkinTemperatureImport.baseline(skinNight, skinNights) }
        DaySummary(
            cardioLoad = cardioLoads[date]?.coerceIn(0, WearLinkDaily.MAX_CARDIO_LOAD),
            epochDay = date.toEpochDay(),
            sleepMinutes = if (shared != null) shared.asleepMinutes.clamped() else night?.let { asleepMinutes(it, stages) },
            awakeMinutes = if (shared != null) shared.awakeMinutes.clamped() else stages?.get(Stage.AWAKE),
            remMinutes = if (shared != null) shared.remMinutes.clamped() else stages?.get(Stage.REM),
            lightMinutes = if (shared != null) shared.lightMinutes.clamped() else stages?.get(Stage.LIGHT),
            deepMinutes = if (shared != null) shared.deepMinutes.clamped() else stages?.get(Stage.DEEP),
            bedMinutes = if (shared != null) shared.inBedMinutes.clamped() else night?.let { Duration.between(it.startTime, it.endTime).toMinutes().toInt().coerceIn(0, WearLinkDaily.MAX_MINUTES) },
            bedStartMinute = if (shared != null) shared.bedStartMinute else night?.let { minuteOfDay(it.startTime, zone) },
            bedEndMinute = if (shared != null) shared.bedEndMinute else night?.let { minuteOfDay(it.endTime, zone) },
            restingBpm = restingBpm?.toInt()?.coerceIn(0, WearLinkProtocol.MAX_BPM),
            // Clamped to what `PUT_DAY` takes: a value past it would make the watch refuse the whole day.
            activeKcal = dayTotals?.activeKcal?.let { Math.round(it).toInt().coerceIn(0, WearLinkDaily.MAX_KCAL) },
            // A workout may run past midnight into this day, so the day before's count too.
            includedWorkouts = held?.workoutStarts?.filter { it.atZone(zone).toLocalDate() in date.minusDays(1)..date }
                ?.map { it.epochSecond }?.sorted(),
            walkedUntil = held?.let { it.walkedUntil?.epochSecond ?: 0L },
            distanceMetres = dayTotals?.distanceMetres?.let { Math.round(it).toInt().coerceIn(0, WearLinkDaily.MAX_DISTANCE_METRES) },
            skinDelta100 = skinBaseline?.let {
                Math.round((skinMedian - it) * 100).toInt().coerceIn(-WearLinkDaily.MAX_SKIN_DELTA100, WearLinkDaily.MAX_SKIN_DELTA100)
            },
            skinNightsNeeded = if (skinMedian != null && skinBaseline == null) {
                WearOsSkinTemperatureImport.nightsToBaseline(skinNights.filter { it.night != skinNight })
            } else {
                null
            },
        )
    }

    private fun Int?.clamped(): Int? = this?.coerceIn(0, WearLinkDaily.MAX_MINUTES)

    private fun minuteOfDay(at: Instant, zone: ZoneId): Int = at.atZone(zone).toLocalTime().toSecondOfDay() / 60

    private enum class Stage { AWAKE, REM, LIGHT, DEEP }

    /** Minutes per stage, or null for a session without stages. A plain "sleeping" stage counts as light. */
    private fun stageMinutes(session: SleepSessionRecord): Map<Stage, Int>? {
        if (session.stages.isEmpty()) return null
        val minutes = HashMap<Stage, Long>()
        for (stage in session.stages) {
            val kind = when (stage.stage) {
                in AWAKE_STAGES -> Stage.AWAKE
                SleepSessionRecord.STAGE_TYPE_REM -> Stage.REM
                SleepSessionRecord.STAGE_TYPE_DEEP -> Stage.DEEP
                SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_SLEEPING -> Stage.LIGHT
                else -> continue
            }
            minutes.merge(kind, Duration.between(stage.startTime, stage.endTime).toMinutes(), Long::plus)
        }
        return minutes.mapValues { (_, value) -> value.toInt().coerceIn(0, WearLinkDaily.MAX_MINUTES) }
    }

    /** The session without its awake stages; the whole session when it has none. */
    private fun asleepMinutes(session: SleepSessionRecord, stages: Map<Stage, Int>?): Int {
        val total = Duration.between(session.startTime, session.endTime).toMinutes().toInt()
        val asleep = if (stages == null) total else stages.filterKeys { it != Stage.AWAKE }.values.sum()
        return asleep.coerceIn(0, WearLinkDaily.MAX_MINUTES)
    }

    /** The local days from [count] - 1 days ago to today, oldest first. */
    fun lastDays(now: Instant, zone: ZoneId, count: Int): List<LocalDate> {
        val today = now.atZone(zone).toLocalDate()
        return (count - 1 downTo 0).map { today.minusDays(it.toLong()) }
    }
}
