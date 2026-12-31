package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import java.time.Instant
import kotlinx.coroutines.CancellationException
import tech.mmarca.openwatch.data.repository.HealthRecordStore

/** The active energy this app wrote that Health Connect's day totals hold: what the watch must not add again. */
data class HeldEnergy(
    /** The starts of the workouts with an energy record. */
    val workoutStarts: List<Instant>,
    /** The newest minute with walking energy; null when there is none. */
    val walkedUntil: Instant?,
)

/** What of this app's own records lies in `[from, to]`, of any watch. */
internal suspend fun HealthRecordStore.heldEnergy(from: Instant, to: Instant): HeldEnergy {
    val ids = ownClientRecordVersions(ActiveCaloriesBurnedRecord::class, from, to).keys
    return HeldEnergy(WearOsWorkoutImport.energyStarts(ids), WearOsStepsImport.walkedUntil(ids))
}

/**
 * The steps are pulled before the workouts, so the minutes of a workout got walking energy while its
 * session was not there yet ([WearOsStepsImport.outsideExerciseSessions]). Its own energy replaces that.
 */
internal suspend fun HealthRecordStore.removeWalkingEnergyInside(workout: WearOsWorkout, salt: String) {
    try {
        val ids = ownClientRecordVersions(ActiveCaloriesBurnedRecord::class, workout.start.minusSeconds(60), workout.end).keys
        val inside = WearOsStepsImport.walkingEnergyInside(ids, salt, workout.start, workout.end)
        if (inside.isNotEmpty()) deleteImportedRecordsByClientIds(ActiveCaloriesBurnedRecord::class, inside)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        WearOsLog.log("walking energy inside a workout: not removed: ${error.javaClass.simpleName}")
    }
}
