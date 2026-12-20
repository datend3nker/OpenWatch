package tech.mmarca.openwatch.wear.workout

import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * What the watch face pill shows. It changes only when a workout starts,
 * pauses, resumes or ends, and when the heart rate recovery after it starts
 * or ends, or when its GPS starts or stops waiting for the app to be opened
 * ([needsApp]); the stopwatch counts by itself in between.
 */
data class WorkoutPillKey(
    val sport: WorkoutSport,
    val paused: Boolean,
    val recovering: Boolean = false,
    val needsApp: Boolean = false,
) {
    /** True when the pill says something instead of the time. */
    val hasState: Boolean get() = paused || recovering || needsApp
}

/**
 * Null when no workout is running and no recovery is measured: then there is no pill. A GPS that waits for the
 * app is only said while the workout asks for GPS: with GPS off there is nothing to tap for.
 */
fun WorkoutUiState.pillKey(): WorkoutPillKey? {
    val sport = sport ?: return null
    if (recovery?.measuring == true) return WorkoutPillKey(sport, paused = false, recovering = true)
    if (!running) return null
    return WorkoutPillKey(sport, paused = snapshot?.paused == true, needsApp = gps && gpsProblem == GpsProblem.NEEDS_APP)
}

/**
 * The time the pill's stopwatch counts from, on the `elapsedRealtime` clock.
 * Null while the pill says something in text instead ([WorkoutPillKey.hasState]):
 * the clock stands still. [activeSeconds] is the time without pauses, so a
 * resume continues from it.
 */
fun stopwatchBaseMillis(key: WorkoutPillKey, activeSeconds: Long, elapsedRealtimeMillis: Long): Long? =
    if (key.hasState) null else elapsedRealtimeMillis - activeSeconds * 1000
