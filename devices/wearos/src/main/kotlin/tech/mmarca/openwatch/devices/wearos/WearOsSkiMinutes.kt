package tech.mmarca.openwatch.devices.wearos

import java.time.temporal.ChronoUnit
import tech.mmarca.openwatch.devices.core.SkiMinuteStore
import tech.mmarca.openwatch.devices.core.SkiSports
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * Keeps the minutes of a ski workout for OpenLink's `ascent.minute` and `steps.minute` observations
 * ([SkiMinuteStore]). Health Connect cannot hold them: a chairlift minute climbs with no steps, so the
 * ascent credit drops it. Only a workout of a ski sport ([SkiSports]; cross-country skiing, which shares skiing's
 * type, is told by [WearOsWorkout.sportId] and left out) and only the minutes from its start
 * (the minute it began in) to its end are asked for, so nothing else leaves the app.
 *
 * A link failure is not caught: it fails the pull before the workout's cursor moves, and the next sync asks again.
 */
internal class WearOsSkiMinutes(private val store: SkiMinuteStore?, private val reader: WearOsSeriesReader) {

    /** Reads and keeps [workout]'s minutes when it is a ski workout; nothing when no bonded watch matches. */
    suspend fun keep(device: BleSensorDevice, workout: WearOsWorkout) {
        if (store == null || !SkiSports.publishes(workout.exerciseType) || WorkoutSport.fromId(workout.sportId)?.crossCountry == true) return
        val from = workout.start.truncatedTo(ChronoUnit.MINUTES)
        val ascent = reader.within(device, WearOsSeries.ASCENT, from, workout.end) ?: return
        val steps = reader.within(device, WearOsSeries.STEPS, from, workout.end) ?: return
        store.add(ascent.associate { it.start.toEpochMilli() to it.metres }, steps.associate { it.start.toEpochMilli() to it.steps })
        WearOsLog.log("ski minutes: ${ascent.size} ascent, ${steps.size} steps kept for the apps allowed to read them")
    }
}
