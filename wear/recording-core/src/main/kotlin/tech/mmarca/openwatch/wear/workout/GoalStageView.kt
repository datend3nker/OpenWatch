package tech.mmarca.openwatch.wear.workout

import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.insights.ShadowReference
import tech.mmarca.healthcalculations.insights.ShadowStatus

/**
 * What the workout's goal page shows, worked out from the goal and the latest snapshot: pure, so the figures
 * (progress, what is left, how far off a pace or a heart rate is) are tested off the watch and the page only draws
 * them. [of] gives null for a workout with no goal ([WorkoutGoal.Open]): that workout has no goal page.
 */
sealed interface GoalStageView {

    /** What an [Amount] counts, which fixes its unit: seconds, metres or kilocalories. */
    enum class Measure { TIME, DISTANCE, CALORIES }

    /**
     * [done] of [target] ([done] null where there is no reading yet: no fix, no body weight). The ring's [fraction]
     * is 0 to 1; [remaining] is what is left, never below 0.
     */
    data class Amount(val measure: Measure, val done: Int?, val target: Int) : GoalStageView {
        val fraction: Float get() = if (done == null) 0f else (done.toFloat() / target).coerceIn(0f, 1f)
        val remaining: Int? get() = done?.let { (target - it).coerceAtLeast(0) }
        val reached: Boolean get() = done != null && done >= target
    }

    /**
     * A target time for a distance ([WorkoutGoal.Pace]): the [distance] ring, the pace to hold on average
     * ([targetSecondsPerKm]) and how far the speed now is from it ([deviation], null without a speed).
     */
    data class PaceTarget(val distance: Amount, val targetSecondsPerKm: Int, val deviation: Deviation?) : GoalStageView

    /** Stay in heart rate zone [zone] ([WorkoutGoal.Zone]): the band in beats a minute, and how far the rate is from it. */
    data class ZoneTarget(val zone: Int, val lowBpm: Int?, val highBpm: Int?, val deviation: Deviation?) : GoalStageView

    /** A round of an interval workout ([WorkoutGoal.Interval]): [work] or rest, [remainingSeconds] of it, then what comes next. */
    data class IntervalRound(
        val work: Boolean,
        val round: Int,
        val rounds: Int,
        val remainingSeconds: Int,
        /** Seconds of the part after this one; null when this is the last. */
        val nextSeconds: Int?,
        val nextWork: Boolean,
    ) : GoalStageView

    /**
     * The step of a plan ([WorkoutGoal.Steps]) the wearer is on, the 0-based [index] of [count], what is [remaining] of
     * it (metres or seconds, as the step counts), what comes [next] (null on the last) and, for a step with a pace or
     * a heart rate to hold, how far off it the wearer is.
     */
    data class PlanStage(
        val index: Int,
        val count: Int,
        val step: WorkoutGoal.Steps.Step,
        val remaining: Int,
        val next: WorkoutGoal.Steps.Step?,
        val deviation: Deviation?,
    ) : GoalStageView

    /**
     * A shadow training ([WorkoutGoal.Shadow]): the [status] against the earlier workout named [label], with [fraction]
     * of its distance done and [position] the lead on a bar from -1 (far behind) to 1 (far ahead).
     */
    data class ShadowRace(val status: ShadowStatus, val label: String, val fraction: Float, val position: Float) : GoalStageView

    /** Every step of the plan is done. */
    data class PlanDone(val count: Int) : GoalStageView

    /** A plan whose first tick has not come yet, or a goal with nothing to show yet. */
    data object Waiting : GoalStageView

    /** Which side of its band a reading is: [BELOW] it, [WITHIN], or [ABOVE]. For a pace, "above" is faster. */
    enum class Side { BELOW, WITHIN, ABOVE }

    enum class Quantity { PACE, HEART_RATE }

    /**
     * How far a [quantity] is from its band: [amount] seconds a kilometre or beats a minute outside it (0 within),
     * [side] says on which side, and [position] is where the reading sits on a bar from -1 (far below) to 1
     * (far above), 0 within the band, for drawing.
     */
    data class Deviation(val quantity: Quantity, val side: Side, val amount: Int, val position: Float)

    companion object {
        /** A pace within this many seconds a kilometre of a pace goal's target counts as on target. */
        const val PACE_TOLERANCE_SECONDS = 5

        /** The deviation bar's reach: a pace this far (seconds a kilometre) outside the band is at the bar's end. */
        const val PACE_BAR_SECONDS = 30

        /** The lead's bar ends here, seconds ahead or behind the shadow. */
        const val SHADOW_BAR_SECONDS = 30

        /** The same for a heart rate, in beats a minute. */
        const val HEART_BAR_BPM = 20

        /** A speed below this is standing still: it has no pace. */
        private const val MIN_SPEED = 0.3

        /**
         * The page for [goal] at [snapshot] (whose [WorkoutSnapshot.activeKcal] is the energy so far), with the plan's
         * [position] and, for a zone goal, its band [zoneBpm]. Null for a workout with no goal.
         */
        fun of(
            goal: WorkoutGoal,
            snapshot: WorkoutSnapshot,
            position: StepsTracker.Position?,
            zoneBpm: IntRange? = null,
            shadow: ShadowStatus? = null,
        ): GoalStageView? = when (goal) {
            is WorkoutGoal.Shadow -> shadow?.let { shadowOf(goal.reference, it) } ?: Waiting
            WorkoutGoal.Open -> null
            is WorkoutGoal.Time -> Amount(Measure.TIME, snapshot.activeSeconds.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), goal.seconds.toInt())
            is WorkoutGoal.Distance -> Amount(Measure.DISTANCE, snapshot.distanceMetres, goal.metres)
            is WorkoutGoal.Calories -> Amount(Measure.CALORIES, snapshot.activeKcal?.toInt(), goal.kcal)
            is WorkoutGoal.Pace -> {
                val target = (goal.seconds * 1000.0 / goal.metres).roundToInt()
                PaceTarget(
                    distance = Amount(Measure.DISTANCE, snapshot.distanceMetres, goal.metres),
                    targetSecondsPerKm = target,
                    deviation = paceDeviation(
                        snapshot.speedMetresPerSecond.takeUnless { snapshot.paused },
                        fast = target - PACE_TOLERANCE_SECONDS,
                        slow = target + PACE_TOLERANCE_SECONDS,
                    ),
                )
            }
            is WorkoutGoal.Zone -> ZoneTarget(
                zone = goal.zone,
                lowBpm = zoneBpm?.first,
                highBpm = zoneBpm?.last,
                deviation = zoneBpm?.let { heartDeviation(snapshot.heartRateBpm.takeUnless { snapshot.paused }, it.first, it.last) },
            )
            is WorkoutGoal.Interval -> intervalOf(goal, snapshot.activeSeconds)
            is WorkoutGoal.Steps -> planOf(goal, snapshot, position)
        }

        private fun shadowOf(reference: ShadowReference, status: ShadowStatus) = ShadowRace(
            status = status,
            label = reference.label,
            fraction = (1f - status.remainingMeters.toFloat() / reference.distanceMeters).coerceIn(0f, 1f),
            position = (status.leadSeconds.toFloat() / SHADOW_BAR_SECONDS).coerceIn(-1f, 1f),
        )

        private fun intervalOf(goal: WorkoutGoal.Interval, activeSeconds: Long): GoalStageView {
            val phase = goal.phaseAt(activeSeconds)
            if (phase.done) return PlanDone(goal.rounds)
            // The last round has no rest after its work; a rest is followed by the next round's work.
            val lastWork = phase.work && phase.round == goal.rounds
            val next = when {
                lastWork -> null
                phase.work -> goal.restSeconds
                else -> goal.workSeconds
            }
            return IntervalRound(phase.work, phase.round, goal.rounds, phase.remainingSeconds, next, nextWork = !phase.work)
        }

        private fun planOf(goal: WorkoutGoal.Steps, snapshot: WorkoutSnapshot, position: StepsTracker.Position?): GoalStageView {
            if (position == null) return Waiting
            val step = position.step
            if (position.done || step == null) return PlanDone(position.count)
            return PlanStage(
                index = position.index,
                count = position.count,
                step = step,
                remaining = position.remaining,
                next = goal.steps.getOrNull(position.index + 1),
                deviation = stepDeviation(step, snapshot),
            )
        }

        /** How a step's pace or heart rate is held right now; null for a step with nothing to hold or no reading. */
        fun stepDeviation(step: WorkoutGoal.Steps.Step, snapshot: WorkoutSnapshot): Deviation? {
            if (snapshot.paused) return null
            val fast = step.paceFast
            val slow = step.paceSlow
            if (fast != null && slow != null) return paceDeviation(snapshot.speedMetresPerSecond, fast, slow)
            val low = step.hrLow
            val high = step.hrHigh
            if (low != null && high != null) return heartDeviation(snapshot.heartRateBpm, low, high)
            return null
        }

        /** The pace for [speedMetresPerSecond] against the band [fast] to [slow] (seconds a kilometre, [fast] the lower). Null without a speed. */
        fun paceDeviation(speedMetresPerSecond: Double?, fast: Int, slow: Int): Deviation? {
            val speed = speedMetresPerSecond?.takeIf { it >= MIN_SPEED } ?: return null
            val pace = (1000.0 / speed).roundToInt()
            return when {
                pace < fast -> Deviation(Quantity.PACE, Side.ABOVE, fast - pace, ((fast - pace).toFloat() / PACE_BAR_SECONDS).coerceIn(0f, 1f))
                pace > slow -> Deviation(Quantity.PACE, Side.BELOW, pace - slow, -((pace - slow).toFloat() / PACE_BAR_SECONDS).coerceIn(0f, 1f))
                else -> Deviation(Quantity.PACE, Side.WITHIN, 0, 0f)
            }
        }

        /** [bpm] against the band [low] to [high]; null without a reading. */
        fun heartDeviation(bpm: Int?, low: Int, high: Int): Deviation? = when {
            bpm == null -> null
            bpm > high -> Deviation(Quantity.HEART_RATE, Side.ABOVE, bpm - high, ((bpm - high).toFloat() / HEART_BAR_BPM).coerceIn(0f, 1f))
            bpm < low -> Deviation(Quantity.HEART_RATE, Side.BELOW, low - bpm, -((low - bpm).toFloat() / HEART_BAR_BPM).coerceIn(0f, 1f))
            else -> Deviation(Quantity.HEART_RATE, Side.WITHIN, 0, 0f)
        }

        /** The beats a minute of zone [zone] (1 to 5) under [basis]: from its lower bound to just under the next's. Null without the zone. */
        fun zoneBand(basis: HeartRateZones.Basis, zone: Int): IntRange? {
            val bounds = basis.boundsBpm
            val lower = bounds.getOrNull(zone - 1) ?: return null
            val upper = bounds.getOrNull(zone)?.minus(1) ?: basis.maxBpm
            return lower..upper
        }

        /** Whether a workout with [goal] has a goal page: any goal or plan, not [WorkoutGoal.Open]. */
        fun hasPage(goal: WorkoutGoal): Boolean = goal != WorkoutGoal.Open
    }
}

/**
 * When a warning buzz may play: at most once in [minGapMillis] (a minute), so a pace that drifts out of its band again
 * and again does not buzz the wrist every quarter minute. The clock is the caller's.
 */
class NudgeLimiter(private val minGapMillis: Long = DEFAULT_GAP_MILLIS) {
    private var last: Long? = null

    /** True, and counted, when a buzz at [nowMillis] is allowed. */
    fun allow(nowMillis: Long): Boolean {
        val before = last
        if (before != null && nowMillis - before in 0 until minGapMillis) return false
        last = nowMillis
        return true
    }

    companion object {
        const val DEFAULT_GAP_MILLIS = 60_000L
    }
}
