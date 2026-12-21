package tech.mmarca.openwatch.wear.workout

/**
 * Where a workout is in its [plan] ([WorkoutGoal.Steps]): a step is done once its distance or time has passed since
 * the step before ended. Fed each tick's snapshot by the recorder; a step by distance waits for a fix, so the plan
 * is dropped for a workout without GPS when one has such a step.
 */
class StepsTracker(private val plan: WorkoutGoal.Steps) {
    /** The step the wearer is on ([step], null once [done]), the [index] from 0 of [count], and what is [remaining] of it. */
    data class Position(
        val index: Int,
        val count: Int,
        val step: WorkoutGoal.Steps.Step?,
        /** Metres or seconds, as the step counts. */
        val remaining: Int,
        val done: Boolean,
    )

    private var index = 0
    private var baseSeconds = 0L
    private var baseMetres = 0

    /** The wearer goes on to the next step now, the one they are on counted done; past the last it is the plan's end. */
    fun next(snapshot: WorkoutSnapshot): Position {
        if (index < plan.steps.size) {
            index++
            baseSeconds = snapshot.activeSeconds
            baseMetres = snapshot.distanceMetres ?: baseMetres
        }
        return advance(snapshot)
    }

    fun advance(snapshot: WorkoutSnapshot): Position {
        val metres = snapshot.distanceMetres ?: baseMetres
        while (index < plan.steps.size) {
            val step = plan.steps[index]
            val used = if (step.byDistance) metres - baseMetres else (snapshot.activeSeconds - baseSeconds).toInt()
            if (used < step.amount) return Position(index, plan.steps.size, step, step.amount - used, done = false)
            index++
            baseSeconds = snapshot.activeSeconds
            baseMetres = metres
            // A step the wearer has covered in one tick is done; the next starts from here.
        }
        return Position(plan.steps.size - 1, plan.steps.size, null, 0, done = true)
    }
}

/**
 * Nudges the wearer who is off the pace of a step ([fastest] to [slowest] seconds a kilometre): too slow or too fast,
 * under [ZoneGuard]'s rule, which counts a speed in decimetres a second as it counts a heart rate in beats.
 */
class PaceGuard(fastest: Int, slowest: Int) {
    enum class Drift { TOO_SLOW, TOO_FAST }

    private val guard = ZoneGuard(lowerBpm = decimetresPerSecond(slowest), upperBpm = decimetresPerSecond(fastest))

    /** [speedMetresPerSecond] null (a pause, no fix) starts the count again. */
    fun check(nowMillis: Long, speedMetresPerSecond: Double?): Drift? =
        when (guard.check(nowMillis, speedMetresPerSecond?.let { (it * 10).toInt() })) {
            ZoneGuard.Drift.TOO_LOW -> Drift.TOO_SLOW
            ZoneGuard.Drift.TOO_HIGH -> Drift.TOO_FAST
            null -> null
        }

    private fun decimetresPerSecond(secondsPerKilometre: Int): Int = 10_000 / secondsPerKilometre
}
