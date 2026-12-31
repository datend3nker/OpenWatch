package tech.mmarca.openwatch.wear

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import tech.mmarca.healthcalculations.insights.DefaultWeeklyIntensityMinutesTarget
import tech.mmarca.healthcalculations.insights.IntensityWorkoutInput
import tech.mmarca.healthcalculations.insights.calculateIntensityMinutes
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.openwatch.wearlink.WorkoutMetrics

/**
 * The intensity ("cardio") minutes the move reminder reads: health-calculations'
 * [calculateIntensityMinutes], day by day, over what the watch itself recorded, against its
 * [DefaultWeeklyIntensityMinutesTarget] for a week from Monday. Vigorous minutes count double.
 */
object MoveCardio {

    /** The day the week of [today] began on. */
    fun weekStart(today: LocalDate): LocalDate = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    /**
     * One day's moderate-equivalent minutes from its heart rate [beats] and its [workouts]. The heart
     * rate counts only when the wearer's age or maximum is known: without them the maximum is a guess
     * from a quiet day's beats, and sitting would count as exercise. The workouts count either way.
     */
    fun dayMinutes(
        day: LocalDate,
        beats: List<WorkoutMetrics.Beat>,
        workouts: List<IntensityWorkoutInput>,
        preferences: WatchPreferences,
    ): Int {
        val profile = preferences.bodyProfile()
        val age = profile.ageYears(day)
        val max = preferences.maxHeartRate
        val samples = if (age == null && max == null) {
            emptyList()
        } else {
            beats.map { HeartRateSample(Instant.ofEpochMilli(it.epochMillis), it.bpm.toLong(), source = "") }
        }
        return calculateIntensityMinutes(
            samples = samples,
            restingHeartRate = preferences.restingHeartRate?.toLong(),
            baselineRestingHeartRate = null,
            observedMaxHeartRate = null,
            activityWindows = emptyList(),
            workouts = workouts,
            dailyActiveCaloriesKcal = null,
            cardioLoadScore = null,
            ageYears = age,
            explicitMaxHeartRate = max?.toLong(),
            sex = profile.sex,
        ).moderateEquivalentMinutes
    }

    /** What a week with [weekMinutes] still lacks of the goal; 0 when reached. */
    fun missingMinutes(weekMinutes: Int): Int = (DefaultWeeklyIntensityMinutesTarget - weekMinutes).coerceAtLeast(0)
}
