package tech.mmarca.openwatch.wear.workout

import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutLines

/**
 * What a workout needs to be saved after the app was killed: written every
 * few seconds while it runs, as one line in the store's state table. The
 * route is not in it; each point is stored as it arrives.
 *
 * `v1 <sportId> <start> <saved> <gps 0|1|s> <distance|-> <steps|-> <ascentDm|-> <pausedSince|-> <pauses> [<goal>]`
 * where `pauses` is `start-end` pairs joined by `,`, or `-`, and `goal` the workout's goal as its header names it
 * ([GoalWatch.header]), written only for a workout that has one. `gps` is `s` for a GPS workout in the saving
 * mode ([GpsSaver]); `0` and `1` are as before, so a line written without the mode parses with it off.
 */
data class WorkoutCheckpoint(
    val sportId: String,
    val startMillis: Long,
    val savedMillis: Long,
    val useGps: Boolean,
    val distanceMetres: Int?,
    val steps: Int?,
    val ascentDecimetres: Int?,
    val pauses: List<WearLinkWorkout.Pause>,
    val pausedSince: Long?,
    val goal: String? = null,
    /** The workout records in the GPS saving mode ([GpsSaver]); an older checkpoint has none, which reads as off. */
    val gpsSaver: Boolean = false,
) {
    fun encode(): String = listOf(
        VERSION,
        sportId,
        startMillis,
        savedMillis,
        if (useGps) (if (gpsSaver) SAVER else 1) else 0,
        distanceMetres ?: NONE,
        steps ?: NONE,
        ascentDecimetres ?: NONE,
        pausedSince ?: NONE,
        if (pauses.isEmpty()) NONE else pauses.joinToString(",") { "${it.startMillis}-${it.endMillis}" },
    ).plus(listOfNotNull(goal)).joinToString(" ")

    companion object {
        private const val VERSION = "v1"
        private const val NONE = "-"

        /** The gps field of a workout in the saving mode: a build before it reads anything but `1` as no GPS, and its older lines never hold it. */
        private const val SAVER = "s"
        private const val FIELDS = 10

        /** Null for text this build cannot read. */
        fun decode(text: String?): WorkoutCheckpoint? = runCatching { parse(text?.trim()?.split(' ').orEmpty()) }.getOrNull()

        private fun parse(f: List<String>): WorkoutCheckpoint? {
            if (f.size !in FIELDS..FIELDS + 1 || f[0] != VERSION) return null
            val pauses = if (f[9] == NONE) {
                emptyList()
            } else {
                f[9].split(',').map { pair ->
                    val (start, end) = pair.split('-')
                    WearLinkWorkout.Pause(start.toLong(), end.toLong())
                }
            }
            return WorkoutCheckpoint(
                sportId = f[1],
                startMillis = f[2].toLong(),
                savedMillis = f[3].toLong(),
                useGps = f[4] == "1" || f[4] == SAVER,
                gpsSaver = f[4] == SAVER,
                distanceMetres = f[5].toIntOrNone(),
                steps = f[6].toIntOrNone(),
                ascentDecimetres = f[7].toIntOrNone(),
                pausedSince = f[8].takeIf { it != NONE }?.toLong(),
                pauses = pauses,
                goal = f.getOrNull(FIELDS)?.takeIf { WearLinkWorkoutLines.isGoal(it) },
            )
        }

        private fun String.toIntOrNone(): Int? = if (this == NONE) null else toInt()
    }
}
