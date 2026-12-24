package tech.mmarca.openwatch.wear.workout

import tech.mmarca.healthcalculations.insights.ShadowReference

/**
 * What the wearer set out to do in a workout, chosen before the start. Pure, so it is testable off the
 * watch: [WorkoutRecorder] asks it of each snapshot, and the screens show what it answers.
 */
sealed interface WorkoutGoal {
    /** How far along, from 0.0; at 1.0 or more all of it is done. Null where this snapshot has no reading for it. */
    fun progress(snapshot: WorkoutSnapshot): Double?

    /** Whether the goal is met at [snapshot]: once its progress is whole, unless the goal says otherwise. */
    fun isMet(snapshot: WorkoutSnapshot): Boolean = (progress(snapshot) ?: 0.0) >= 1.0

    /** Whether the goal is met or missed at all; a zone goal is neither, its time in the zone says how it went. */
    val hasVerdict: Boolean get() = true

    /** The id the service's intent carries; [fromId] reads it back. */
    val id: String

    /** How the workout's header names the goal. */
    val headerId: String get() = id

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

    /**
     * [metres] in [seconds]: a target time for a distance. Progress is the distance; [aheadSeconds] is the plan's gap.
     * Met only when the distance came within the time: 5 km in 40 minutes is not 5 km in 25.
     */
    data class Pace(val metres: Int, val seconds: Int) : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double? = snapshot.distanceMetres?.let { it.toDouble() / metres }
        override fun isMet(snapshot: WorkoutSnapshot): Boolean =
            (snapshot.distanceMetres ?: 0) >= metres && snapshot.activeSeconds <= seconds
        override val id get() = "pace:$metres:$seconds"

        /**
         * Seconds ahead of the plan (positive) or behind (negative): the time the plan would have needed for the
         * distance covered, less the active time taken. Null without a distance.
         */
        fun aheadSeconds(snapshot: WorkoutSnapshot): Int? =
            snapshot.distanceMetres?.let { (it.toDouble() * seconds / metres - snapshot.activeSeconds).toInt() }
    }

    /**
     * Stay in heart rate zone [zone] (1 to 5): no progress, the recorder nudges when the rate leaves it. Never met
     * or missed ([hasVerdict]): the phone reads the workout's time in the zone instead.
     */
    data class Zone(val zone: Int) : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double? = null
        override fun isMet(snapshot: WorkoutSnapshot): Boolean = false
        override val hasVerdict: Boolean get() = false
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

    /**
     * A shadow training: [reference], an earlier workout, to run against ([ShadowRun] says where the wearer stands).
     * Met when its distance is done within the shadow's time, which only [ShadowRun] can say. The header names it as a
     * pace goal, the sentence the phones already read.
     */
    data class Shadow(val reference: ShadowReference) : WorkoutGoal {
        override fun progress(snapshot: WorkoutSnapshot): Double? = null
        override fun isMet(snapshot: WorkoutSnapshot): Boolean = false
        override val id get() = SHADOW_ID
        override val headerId get() = "pace:${reference.distanceMeters}:${reference.targetSeconds}"
    }

    /**
     * A plan of [steps], one after the other, each a distance or a time, with a pace to hold where it has one: a warm-up,
     * two blocks at tempo and a cool-down. Where the wearer is in it depends on what came before, so [StepsTracker]
     * answers that; the goal itself only names the plan. Met when the last step is done ([StepsTracker.Position.done]).
     */
    data class Steps(val steps: List<Step>) : WorkoutGoal {
        /**
         * [amount] metres ([byDistance]) or seconds, with a pace to hold, in seconds a kilometre, between
         * [paceFast] and [paceSlow] (both or neither): 4:00 to 4:59 is 240 to 299, or a heart rate to hold, in beats
         * a minute, between [hrLow] and [hrHigh] (both or neither). A step has one of the two at most.
         */
        data class Step(
            val byDistance: Boolean,
            val amount: Int,
            val paceFast: Int? = null,
            val paceSlow: Int? = null,
            val hrLow: Int? = null,
            val hrHigh: Int? = null,
        ) {
            val hasPace: Boolean get() = paceFast != null && paceSlow != null
            val hasHeartRate: Boolean get() = hrLow != null && hrHigh != null

            /** The hard steps of a plan are the ones with something to hold. */
            val hasTarget: Boolean get() = hasPace || hasHeartRate
            val id: String
                get() = (if (byDistance) "d" else "t") + amount + when {
                    hasPace -> "p$paceFast-$paceSlow"
                    hasHeartRate -> "h$hrLow-$hrHigh"
                    else -> ""
                }
        }

        override fun progress(snapshot: WorkoutSnapshot): Double? = null
        override fun isMet(snapshot: WorkoutSnapshot): Boolean = false
        override val id get() = "plan:" + steps.joinToString(":") { it.id }
    }

    companion object {
        /** A shadow's [id]: the reference does not fit in an id, so the caller of [fromId] brings it. */
        const val SHADOW_ID = "shadow"

        /** A day: no time, pace or interval part is longer. */
        private const val MAX_SECONDS = 86_400
        private const val MAX_METRES = 1_000_000
        private const val MAX_KCAL = 10_000
        private const val MAX_INTERVAL_PART_SECONDS = 3_600
        private const val MAX_ROUNDS = 100
        const val MAX_STEPS = 20
        private const val MIN_PACE_SECONDS = 100
        private const val MIN_BPM = 30
        private const val MAX_BPM = 250
        private val STEP = Regex("([dt])([0-9]{1,6})(?:p([0-9]{3})-([0-9]{3})|h([0-9]{2,3})-([0-9]{2,3}))?")

        private fun stepsFrom(tokens: List<String>): WorkoutGoal {
            if (tokens.isEmpty() || tokens.size > MAX_STEPS) return Open
            val steps = tokens.map { token ->
                val m = STEP.matchEntire(token)?.groupValues ?: return Open
                val byDistance = m[1] == "d"
                val amount = m[2].toInt().takeIf { it in 1..(if (byDistance) MAX_METRES else MAX_SECONDS) } ?: return Open
                if (m[5].isNotEmpty()) {
                    val low = m[5].toInt()
                    val high = m[6].toInt()
                    if (low < MIN_BPM || high > MAX_BPM || low > high) return Open
                    return@map Steps.Step(byDistance, amount, hrLow = low, hrHigh = high)
                }
                if (m[3].isEmpty()) return@map Steps.Step(byDistance, amount)
                val fast = m[3].toInt()
                val slow = m[4].toInt()
                if (fast < MIN_PACE_SECONDS || fast > slow) return Open
                Steps.Step(byDistance, amount, fast, slow)
            }
            return Steps(steps)
        }

        /**
         * The goal [id] names; [Open] for anything unknown or out of bounds (a goal can come from any OpenLink app),
         * so a stale intent never fails a start.
         */
        fun fromId(id: String?, shadow: ShadowReference? = null): WorkoutGoal {
            if (id == SHADOW_ID) return shadow?.let(::Shadow) ?: Open
            val parts = id?.split(':') ?: return Open
            if (parts[0] == "plan") return stepsFrom(parts.drop(1))
            val n = parts.drop(1).map { it.toIntOrNull()?.takeIf { v -> v > 0 } ?: return Open }
            fun within(vararg limits: Int) = n.size == limits.size && n.indices.all { n[it] <= limits[it] }
            return when {
                parts[0] == "interval" && within(MAX_INTERVAL_PART_SECONDS, MAX_INTERVAL_PART_SECONDS, MAX_ROUNDS) ->
                    Interval(n[0], n[1], n[2])
                parts[0] == "pace" && within(MAX_METRES, MAX_SECONDS) -> Pace(n[0], n[1])
                parts[0] == "time" && within(MAX_SECONDS) -> Time(n[0].toLong())
                parts[0] == "distance" && within(MAX_METRES) -> Distance(n[0])
                parts[0] == "calories" && within(MAX_KCAL) -> Calories(n[0])
                parts[0] == "zone" && within(5) -> Zone(n[0])
                else -> Open
            }
        }
    }
}

/** The goal is met once, at the first snapshot that meets it ([WorkoutGoal.isMet]): the cue plays then and not again. */
class GoalWatch(private val goal: WorkoutGoal, reached: Boolean = false) {
    var reached = reached
        private set

    /** True exactly once: at the snapshot that meets the goal. */
    fun reachedAt(snapshot: WorkoutSnapshot): Boolean = goal.isMet(snapshot) && reach()

    /** True exactly once: for a goal that only its own state can say is met ([WorkoutGoal.Steps]). */
    fun reach(): Boolean {
        if (reached) return false
        reached = true
        return true
    }

    /** The goal as the workout's header names it: its id, with `!` once met; null for none. */
    fun header(): String? = goal.takeIf { it != WorkoutGoal.Open }?.let { it.headerId + if (reached) "!" else "" }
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

    /**
     * [bpm] null (a pause, no reading) starts the count again, so a rate outside before a pause is not nudged at
     * once after it. Below the zone in the first [WARM_UP_SECONDS] of [activeSeconds] counts as inside: the rate
     * is still climbing.
     */
    fun check(nowMillis: Long, bpm: Int?, activeSeconds: Long = Long.MAX_VALUE): Drift? {
        val drift = when {
            bpm == null -> null
            bpm < lowerBpm -> Drift.TOO_LOW.takeIf { activeSeconds >= WARM_UP_SECONDS }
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

        /** An app choice: about the time a heart rate takes to reach an easy effort's level. */
        const val WARM_UP_SECONDS = 180L
    }
}
