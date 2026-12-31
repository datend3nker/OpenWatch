package tech.mmarca.openwatch.wear.workout

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import tech.mmarca.healthcalculations.insights.WorkoutEnergyResult
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.wear.MetricStore
import tech.mmarca.openwatch.wear.TileDay
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.StartProfileZones
import tech.mmarca.openwatch.wear.WearMetrics
import tech.mmarca.openwatch.wearlink.WearLinkStartProfile
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WorkoutMetrics

/** A pool swim's lengths and, with a pool length set, their distance. */
data class SwimTotals(val lengths: List<WearLinkWorkout.Segment>, val distanceMetres: Int?)

/**
 * A saved workout's figures on the watch, by the same [WorkoutMetrics] the
 * phone writes to Health Connect: the workout with its pauses and route as
 * the store keeps it, the heart rate the watch recorded over it, and the
 * zones and the body profile the phone sent ([settings]). Reads the store:
 * call it off the main thread.
 */
internal class WorkoutFigures(
    private val store: MetricStore,
    private val settings: () -> WatchPreferences,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val workouts = WorkoutStore(MetricStoreWorkoutRows(store))

    /** The lengths stored for the pool swim that began at [startMillis]; null when there are none (yet). */
    fun swim(startMillis: Long): SwimTotals? {
        val workout = saved(startMillis) ?: return null
        return workout.segments.size.takeIf { it > 0 }?.let { SwimTotals(workout.segments, workout.distanceMetres) }
    }

    private fun saved(startMillis: Long) = workouts.workoutsSince(startMillis - 1, 1).items.firstOrNull()?.takeIf { it.startMillis == startMillis }

    /** The figures of the workout that began at [startMillis]; null when the store holds none. */
    fun of(startMillis: Long, profile: WearLinkStartProfile? = null): WorkoutMetrics.Summary? {
        val workout = saved(startMillis) ?: return null
        val beats = store.workoutBeats(workout)
        val prefs = settings()
        val day = workoutDay(workout, zone())
        // A recorded workout whose start brought a profile counts its zones on it; the settings are not touched.
        val bounds = profile?.let { StartProfileZones.bounds(prefs, it) }.orEmpty()
        return WorkoutMetrics.summarize(workout, beats, StartProfileZones.basis(prefs, profile), prefs.bodyProfile(), day, zoneBounds = bounds)
    }

}

/** The day [workout] began on, which its figures' age rests on. */
private fun workoutDay(workout: WearLinkWorkout, zone: ZoneId): LocalDate = Instant.ofEpochMilli(workout.startMillis).atZone(zone).toLocalDate()

/** The heart rate the watch recorded over [workout]: one a second at most, and a workout lasts at most a day. */
private fun MetricStore.workoutBeats(workout: WearLinkWorkout): List<WorkoutMetrics.Beat> =
    since(WearMetrics.HEART_RATE, workout.startMillis - 1, TileDay.MAX_HEART_RATE_SAMPLES_PER_DAY, workout.endMillis + 1)
        .map { WorkoutMetrics.Beat(it.epochMillis, it.bpm) }

/** The active energy of the saved [workout] with [body], by the estimate the phone writes; null without one. */
internal fun MetricStore.workoutActiveKcal(workout: WearLinkWorkout, body: BodyProfile, zone: ZoneId): Double? =
    (WorkoutMetrics.energy(workout, workoutBeats(workout), body, workoutDay(workout, zone)) as? WorkoutEnergyResult.Estimate)?.activeKcal
