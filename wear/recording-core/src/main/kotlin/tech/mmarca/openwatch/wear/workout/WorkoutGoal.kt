package tech.mmarca.openwatch.wear.workout

/**
 * What the wearer set out to do in a workout, chosen before the start. Pure, so it is testable off the
 * watch: [WorkoutRecorder] asks it of each snapshot, and the screens show what it answers.
 */
sealed interface WorkoutGoal {
    /** How far along, from 0.0; at 1.0 or more the goal is reached. Null where this snapshot has no reading for it. */
    fun progress(snapshot: WorkoutSnapshot): Double?

    /** The id the service's intent carries; [fromId] reads it back. */
    val id: String

    /** No goal: the workout runs until it is stopped. */
    data object Open : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double? = null
        override val id = "open"
    }

    /** [seconds] of active time. */
    data class Time(val seconds: Long) : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double = snapshot.activeSeconds.toDouble() / seconds
        override val id get() = "time:$seconds"
    }

    /** [metres] covered, for a sport that measures a distance. */
    data class Distance(val metres: Int) : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double? = snapshot.distanceMetres?.let { it.toDouble() / metres }
        override val id get() = "distance:$metres"
    }

    /** [kcal] of energy above rest, which the recorder estimates as the workout goes ([WorkoutSnapshot.activeKcal]). */
    data class Calories(val kcal: Int) : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double? = snapshot.activeKcal?.let { it / kcal }
        override val id get() = "calories:$kcal"
    }

    /** [metres] in [seconds]: a target time for a distance. Progress is the distance; [aheadSeconds] is the plan's gap. */
    data class Pace(val metres: Int, val seconds: Int) : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double? = snapshot.distanceMetres?.let { it.toDouble() / metres }
        override val id get() = "pace:$metres:$seconds"

        /**
         * Seconds ahead of the plan (positive) or behind (negative): the time the plan would have needed for the
         * distance covered, less the active time taken. Null without a distance.
         */
        fun aheadSeconds(snapshot: WorkoutSnapshot): Int? =
            snapshot.distanceMetres?.let { (it.toDouble() * seconds / metres - snapshot.activeSeconds).toInt() }
    }

    /** Stay in heart rate zone [zone] (1 to 5): no progress, the recorder nudges when the rate leaves it. */
    data class Zone(val zone: Int) : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double? = null
        override val id get() = "zone:$zone"
    }

    /**
     * [rounds] rounds of [workSeconds] hard, then [restSeconds] easy, counted in active time: no warm-up, the
     * first round starts with the workout. [phaseAt] says where the wearer is, which the recorder cues on.
     */
    data class Interval(val workSeconds: Int, val restSeconds: Int, val rounds: Int) : WorkoutGoal {
        val totalSeconds: Int get() = (workSeconds + restSeconds) * rounds - restSeconds

        override fun progress(snapshot: WorkoutSnapshot): Double = snapshot.activeSeconds.toDouble() / totalSeconds
        override val id get() = "interval:$workSeconds:$restSeconds:$rounds"

        /** The phase [activeSeconds] into the workout; [Phase.done] after the last work period. */
        fun phaseAt(activeSeconds: Long): Phase {
            if (activeSeconds >= totalSeconds) return Phase(work = false, round = rounds, remainingSeconds = 0, done = true)
            val cycle = workSeconds + restSeconds
            val round = (activeSeconds / cycle).toInt()
            val into = (activeSeconds % cycle).toInt()
            return if (into < workSeconds) Phase(true, round + 1, workSeconds - into, false)
            else Phase(false, round + 1, cycle - into, false)
        }

        data class Phase(val work: Boolean, val round: Int, val remainingSeconds: Int, val done: Boolean)
    }

    companion object {
        /** The goal [id] names; [Open] for anything unknown, so a stale intent never fails a start. */
        fun fromId(id: String?): WorkoutGoal {
            val parts = id?.split(':') ?: return Open
            if (parts[0] == "interval") {
                val n = parts.drop(1).map { it.toIntOrNull() ?: return Open }
                return if (n.size == 3 && n.all { it > 0 }) Interval(n[0], n[1], n[2]) else Open
            }
            if (parts[0] == "pace") {
                val n = parts.drop(1).map { it.toIntOrNull() ?: return Open }
                return if (n.size == 2 && n.all { it > 0 }) Pace(n[0], n[1]) else Open
            }
            val kind = parts[0]
            val value = parts.getOrNull(1)?.toLongOrNull()
            return when {
                value == null || value <= 0 -> Open
                kind == "time" -> Time(value)
                kind == "distance" -> Distance(value.toInt())
                kind == "calories" -> Calories(value.toInt())
                kind == "zone" && value in 1L..5L -> Zone(value.toInt())
                else -> Open
            }
        }
    }
}

/** The goal is met once, at the first snapshot that has it at 1.0: the cue plays then and not again. */
class GoalWatch(private val goal: WorkoutGoal) {
    var reached = false
        private set

    /** True exactly once: at the snapshot that reaches the goal. */
    fun reachedAt(snapshot: WorkoutSnapshot): Boolean {
        if (reached) return false
        val progress = goal.progress(snapshot) ?: return false
        if (progress < 1.0) return false
        reached = true
        return true
    }
}

/**
 * A heart rate zone to stay in ([lowerBpm] to [upperBpm]). [check] says when to nudge the wearer: after
 * [SETTLE_SECONDS] outside the zone, once, and again only after the wearer was back inside, so a rate that
 * hovers on the edge does not buzz every second.
 */
class ZoneGuard(private val lowerBpm: Int, private val upperBpm: Int) {
    enum class Drift { TOO_LOW, TOO_HIGH }

    private var outsideSince: Long? = null
    private var nudged = false

    fun check(nowMillis: Long, bpm: Int?): Drift? {
        if (bpm == null) return null
        val drift = when {
            bpm < lowerBpm -> Drift.TOO_LOW
            bpm > upperBpm -> Drift.TOO_HIGH
            else -> null
        }
        if (drift == null) {
            outsideSince = null
            nudged = false
            return null
        }
        val since = outsideSince ?: nowMillis.also { outsideSince = it }
        if (nudged || nowMillis - since < SETTLE_SECONDS * 1000) return null
        nudged = true
        return drift
    }

    companion object {
        const val SETTLE_SECONDS = 15L
    }
}
