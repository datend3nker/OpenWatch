package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.LocalDate
import tech.mmarca.healthcalculations.insights.CardioLoadTimeWindow
import tech.mmarca.healthcalculations.insights.calculateCardioLoad
import tech.mmarca.healthcalculations.model.DailySteps
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.insightHeartRate
import tech.mmarca.openwatch.wearlink.WorkoutMetrics

/**
 * One day's cardio load from what the watch itself recorded: health-calculations'
 * [calculateCardioLoad], the score OpenVitals gives the same day.
 */
object DayCardioLoad {

    /**
     * Null for a day without heart rate and steps: nothing was recorded, which is not a rest day.
     * The heart rate goes in as the phone reads it ([insightHeartRate]).
     */
    fun of(
        day: LocalDate,
        dayStart: Instant,
        beats: List<WorkoutMetrics.Beat>,
        steps: Long,
        workouts: List<CardioLoadTimeWindow>,
        restingBpm: Int?,
        baselineRestingBpm: Int?,
        preferences: WatchPreferences,
    ): Int? {
        if (beats.isEmpty() && steps <= 0) return null
        val profile = preferences.bodyProfile()
        return calculateCardioLoad(
            steps = DailySteps(date = day, steps = steps, distanceMeters = 0.0),
            samples = insightHeartRate(
                beats.map { HeartRateSample(Instant.ofEpochMilli(it.epochMillis), it.bpm.toLong(), source = "") },
                dayStart,
            ),
            restingHeartRate = restingBpm?.toLong(),
            baselineRestingHeartRate = (baselineRestingBpm ?: preferences.restingHeartRate)?.toLong(),
            observedMaxHeartRate = null,
            activityWindows = workouts,
            ageYears = profile.ageYears(day),
            explicitMaxHeartRate = preferences.maxHeartRate?.toLong(),
            sex = profile.sex,
        ).score
    }
}
