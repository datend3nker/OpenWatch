package tech.mmarca.openwatch.wear.workout

import tech.mmarca.healthcalculations.signal.MovementRhythm
import tech.mmarca.openwatch.wear.MovementMinute
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * Sees a walk or a run in the step minutes the watch keeps anyway, and a ride in those and the heart rate
 * ([detectRide]), so no sensor has to run for it.
 *
 * A run of minutes with a step rate of at least [WALK_FLOOR] that has lasted
 * [MIN_MINUTES] and is still on is a walk; with a median of [RUN_CADENCE] or
 * more it is a run, offered after [RUN_MINUTES] already. One slower minute inside the run (a crossing) does not
 * break it, if it still has [DIP_FLOOR] steps and a minute above the floor
 * comes before it. The newest minute, still being written, is left out. The
 * numbers are judgement, not fitted to data; they are to be tuned on
 * wearers' own days.
 *
 * Where the watch has the vendor's continuous accelerometer, its minutes of movement
 * ([MovementMinute], `WearMetrics.MOVEMENT`) are read beside the steps: a minute whose arm swing
 * looked like a walk or a run counts as one whatever steps it was given (the step counter of a
 * dozing watch reports late, and the steps are spread evenly over the minutes), and a run is told
 * by its minutes of running. For a ride, a minute whose wrist shook like a ride's needs
 * [RIDE_SHAKE_BPM_ALLOWANCE] less heart rate. A swim is told by those minutes alone ([detectSwim]).
 * Without those minutes it is the steps alone. Pure.
 *
 * App heuristic: no published source for [WALK_FLOOR], [RUN_CADENCE], [MIN_MINUTES], [RUN_MINUTES], [DIP_FLOOR],
 * [MAX_IDLE_MINUTES] or the ride rules ([RIDE_SHAKE_BPM_ALLOWANCE], [RIDE_BACKED_MINUTES]).
 */
object ActivityDetector {

    /** [heartRateBpm]: the median of the minutes' heart rates, for a ride. */
    data class Detection(val sport: WorkoutSport, val startMillis: Long, val minutes: Int, val steps: Int, val heartRateBpm: Int? = null)

    /**
     * Steps a minute that make a minute of a walk: an unhurried walk's pace, so a stroll counts. Moving about a shop or a
     * kitchen stays under it, or does not keep it up for [MIN_MINUTES].
     */
    const val WALK_FLOOR = 80

    /** Steps a minute below which the run of minutes breaks. */
    const val DIP_FLOOR = 30

    /** Steps a minute, the median over the run, from which it is a run and not a walk. */
    const val RUN_CADENCE = 140

    /** Minutes a walk, or a ride on the heart rate alone, must have lasted before the watch offers it. */
    const val MIN_MINUTES = 10

    /** Minutes a run must have lasted before the watch offers it: a run is told sooner than a walk, by its cadence. */
    const val RUN_MINUTES = 8

    /** The run must reach this close to now: an activity that ended minutes ago is not offered. */
    const val MAX_IDLE_MINUTES = 2

    private const val MINUTE_MILLIS = 60_000L

    /** Bpm a ride's minute may lie under the riding heart rate when the wrist shook like a ride's. */
    const val RIDE_SHAKE_BPM_ALLOWANCE = 10

    /**
     * Minutes still on a ride (a stop at a light or a junction) that do not break it, if a minute of the ride lies before them;
     * one only on a watch without the movement's minutes.
     */
    const val RIDE_MAX_STOP_MINUTES = 3

    /**
     * Minutes a ride must have lasted when the wrist shook like a ride's for at least [RIDE_BACKED_SHARE] of them:
     * the movement tells a ride on its own, so it is offered as soon as Samsung Health offers one. On the heart rate
     * alone a ride waits [MIN_MINUTES]: a raised heart rate while sitting (an evening on the sofa, a sauna) lasts a few
     * minutes often enough.
     */
    const val RIDE_BACKED_MINUTES = 3

    /** The share of a ride's minutes whose movement was a ride's, from which [RIDE_BACKED_MINUTES] is enough. */
    const val RIDE_BACKED_SHARE = 2.0 / 3

    private fun kinds(movement: List<MovementMinute>, newest: Long): Map<Long, MovementRhythm.Kind> =
        movement.filter { it.epochMillis <= newest }.associate { it.epochMillis to it.kind }

    private fun MovementRhythm.Kind?.onFoot() = this == MovementRhythm.Kind.WALK || this == MovementRhythm.Kind.RUN

    /** The walk or run [rows] and [movement] end in at [nowMillis], or null. */
    fun detect(rows: List<WearLinkProtocol.StepMinute>, nowMillis: Long, movement: List<MovementMinute> = emptyList()): Detection? {
        val newest = nowMillis - Math.floorMod(nowMillis, MINUTE_MILLIS) - MINUTE_MILLIS
        val byMinute = rows.filter { it.epochMillis <= newest }.associate { it.epochMillis to it.steps }
        val kindBy = kinds(movement, newest)
        fun walking(minute: Long) = (byMinute[minute] ?: 0) >= WALK_FLOOR || kindBy[minute].onFoot()
        val qualifying = span(newest, byMinute, ::walking) ?: return null
        val first = qualifying.last()
        val last = qualifying.first()
        val minutes = ((last - first) / MINUTE_MILLIS).toInt() + 1
        val told = qualifying.mapNotNull { kindBy[it]?.takeIf { kind -> kind.onFoot() } }
        // Either sign of a run is one: the rhythm's strength rests on a scale not yet checked, and a cadence of 140 is no walk's.
        val toldRun = told.size * 2 > qualifying.size && told.count { it == MovementRhythm.Kind.RUN } * 2 > told.size
        val running = toldRun || qualifying.map { byMinute[it] ?: 0 }.sorted()[qualifying.size / 2] >= RUN_CADENCE
        if (minutes < if (running) RUN_MINUTES else MIN_MINUTES) return null
        val steps = (first..last step MINUTE_MILLIS).sumOf { byMinute[it] ?: 0 }
        return Detection(if (running) WorkoutSport.RUNNING else WorkoutSport.WALKING, first, minutes, steps)
    }

    /**
     * The run at the end of a walk: the newest minutes with a run's cadence ([RUN_CADENCE]) or a runner's arm swing,
     * across single slower minutes, that have lasted [RUN_MINUTES]; or null. [detect] reads the whole walk and its
     * median, so a run after a long walk is a walk to it.
     */
    fun detectRun(
        rows: List<WearLinkProtocol.StepMinute>,
        nowMillis: Long,
        movement: List<MovementMinute> = emptyList(),
        minMinutes: Int = RUN_MINUTES,
    ): Detection? {
        val newest = nowMillis - Math.floorMod(nowMillis, MINUTE_MILLIS) - MINUTE_MILLIS
        val byMinute = rows.filter { it.epochMillis <= newest }.associate { it.epochMillis to it.steps }
        val kindBy = kinds(movement, newest)
        fun running(minute: Long) = (byMinute[minute] ?: 0) >= RUN_CADENCE || kindBy[minute] == MovementRhythm.Kind.RUN
        val qualifying = span(newest, byMinute, ::running) ?: return null
        val first = qualifying.last()
        val last = qualifying.first()
        val minutes = ((last - first) / MINUTE_MILLIS).toInt() + 1
        if (minutes < minMinutes) return null
        return Detection(WorkoutSport.RUNNING, first, minutes, (first..last step MINUTE_MILLIS).sumOf { byMinute[it] ?: 0 })
    }

    /** Minutes of a run's cadence that end a ride the watch started by itself: no one rides at that cadence. */
    const val RIDE_HANDOVER_MINUTES = 3

    /**
     * What ends the [current] workout the watch started by itself, at [nowMillis], and where: a run of
     * [RIDE_HANDOVER_MINUTES] or a walk after a ride, a run after a walk; or null. The caller ends the current one at
     * the [Detection.startMillis] and lets the new one be found. Pure.
     */
    fun takeover(
        current: WorkoutSport,
        rows: List<WearLinkProtocol.StepMinute>,
        nowMillis: Long,
        movement: List<MovementMinute> = emptyList(),
    ): Detection? = when (current) {
        WorkoutSport.BIKING -> detectRun(rows, nowMillis, movement, RIDE_HANDOVER_MINUTES) ?: detect(rows, nowMillis, movement)
        WorkoutSport.WALKING -> detectRun(rows, nowMillis, movement)
        else -> null
    }

    /**
     * The minutes that [counts], newest first: the newest lies at most [MAX_IDLE_MINUTES] before [newest], and one
     * slower minute between two of them (a crossing) does not break them if it still has [DIP_FLOOR] steps. A minute
     * with a movement row but too few steps is no crossing: with the platform's movement every worn minute has one.
     */
    private fun span(newest: Long, byMinute: Map<Long, Int>, counts: (Long) -> Boolean): List<Long>? {
        val last = (0..MAX_IDLE_MINUTES).map { newest - it * MINUTE_MILLIS }.firstOrNull(counts) ?: return null
        val qualifying = arrayListOf(last)
        var minute = last
        while (true) {
            val before = minute - MINUTE_MILLIS
            when {
                counts(before) -> qualifying += before
                (byMinute[before] ?: 0) >= DIP_FLOOR && counts(before - MINUTE_MILLIS) -> Unit
                else -> break
            }
            minute = before
        }
        return qualifying
    }

    /**
     * g: a minute whose wrist moved less than this (the larger of its spread and its shaking) is no
     * minute of a ride, whatever the heart rate: a still wrist is a sitting or lying wearer. Every
     * cycling minute of PAMAP2 and HHAR moved it by 0.12 g or more, lying and sitting by 0.02 at most.
     * A night where the pulse read double its rate was taken for a three-hour ride without it.
     */
    const val RIDE_MIN_MOVEMENT_G = 0.05

    /** The minutes of [movement] whose wrist stayed still (below [RIDE_MIN_MOVEMENT_G]). */
    private fun still(movement: List<MovementMinute>): Set<Long> =
        movement.filter { maxOf(it.sdG, it.shakeG) < RIDE_MIN_MOVEMENT_G }.mapTo(HashSet()) { it.epochMillis }

    /** Minutes at a pool's edge, between lengths, that do not break a swim if a minute of the swim lies before them. */
    const val SWIM_MAX_REST_MINUTES = 2

    /**
     * The swim [movement] ends in at [nowMillis], or null: minutes whose stroke looked like a swim
     * ([MovementRhythm.Kind.SWIM]), with up to [SWIM_MAX_REST_MINUTES] at the edge between them, that
     * have lasted [MIN_MINUTES], reach this close to now, and are strokes for most of their span. The
     * heart rate is not asked: in water the optical sensor reads poorly. Offered as a pool swim, the
     * sport the watch records; never started by itself (the monitor asks).
     */
    fun detectSwim(movement: List<MovementMinute>, nowMillis: Long): Detection? {
        val newest = nowMillis - Math.floorMod(nowMillis, MINUTE_MILLIS) - MINUTE_MILLIS
        val kindBy = kinds(movement, newest)
        fun swimming(minute: Long) = kindBy[minute] == MovementRhythm.Kind.SWIM
        val last = (0..MAX_IDLE_MINUTES).map { newest - it * MINUTE_MILLIS }.firstOrNull(::swimming) ?: return null
        var first = last
        var minute = last
        while (true) {
            val before = (1..SWIM_MAX_REST_MINUTES + 1).map { minute - it * MINUTE_MILLIS }.firstOrNull(::swimming) ?: break
            first = before
            minute = before
        }
        val minutes = ((last - first) / MINUTE_MILLIS).toInt() + 1
        if (minutes < MIN_MINUTES) return null
        // Four stroke minutes among ten of rest are no swim: most of the span must be strokes.
        val strokes = (first..last step MINUTE_MILLIS).count(::swimming)
        if (strokes * 2 <= minutes) return null
        return Detection(WorkoutSport.SWIMMING_POOL, first, minutes, steps = 0)
    }

    /** Minutes at the end of an activity with no sign of it, after which a workout the watch started by itself ends. */
    const val END_MINUTES = 5

    /** For this long after a workout ended nothing may begin: changing, and walking or riding off, are its tail. */
    const val AFTER_WORKOUT_MINUTES = 10

    /**
     * Whether the wearer has stopped the [sport] the watch started by itself: for [END_MINUTES] whole minutes up to [nowMillis]
     * no step minute reaches [DIP_FLOOR] steps (a walk or a run), or no minute's median heart rate reaches [ridingBpm]
     * (a ride, whose minutes also have fewer than [DIP_FLOOR] steps and no walking rhythm: walking off the bike ends it; without a [ridingBpm] it never ends by itself), or no minute's stroke was a swim's
     * (a pool swim). A minute without a row is no sign of it. Pure.
     */
    fun ended(
        sport: WorkoutSport,
        steps: List<WearLinkProtocol.StepMinute>,
        heartRate: List<WearLinkProtocol.HeartRateSample>,
        nowMillis: Long,
        ridingBpm: Int?,
        movement: List<MovementMinute> = emptyList(),
    ): Boolean {
        val newest = nowMillis - Math.floorMod(nowMillis, MINUTE_MILLIS) - MINUTE_MILLIS
        val minutes = (0 until END_MINUTES).map { newest - it * MINUTE_MILLIS }
        if (sport == WorkoutSport.BIKING) {
            val threshold = ridingBpm ?: return false
            val bpmBy = medianPerMinute(heartRate, newest)
            val still = still(movement)
            val kindBy = kinds(movement, newest)
            val stepsBy = steps.associate { it.epochMillis to it.steps }
            // The allowance a ride was found with keeps it going too, or a ride found by it would end after five minutes.
            fun floor(minute: Long) = if (kindBy[minute] == MovementRhythm.Kind.RIDE) threshold - RIDE_SHAKE_BPM_ALLOWANCE else threshold
            // Walking off the bike keeps the heart rate up: a minute on foot is no minute of a ride, as in [detectRide].
            fun onFootNow(minute: Long) = (stepsBy[minute] ?: 0) >= DIP_FLOOR || kindBy[minute].onFoot()
            return minutes.none { (bpmBy[it] ?: 0) >= floor(it) && it !in still && !onFootNow(it) }
        }
        if (sport == WorkoutSport.SWIMMING_POOL) {
            val kindBy = kinds(movement, newest)
            return minutes.none { kindBy[it] == MovementRhythm.Kind.SWIM }
        }
        val stepsBy = steps.associate { it.epochMillis to it.steps }
        val kindBy = kinds(movement, newest)
        return minutes.none { (stepsBy[it] ?: 0) >= DIP_FLOOR || kindBy[it].onFoot() }
    }

    /**
     * Where a workout [ended] at [nowMillis] is cut: the start of the [END_MINUTES] idle minutes it looked
     * at, so the workout does not carry them in its duration, its pace and its heart rate. Pure.
     */
    fun stoppedAt(nowMillis: Long): Long = nowMillis - Math.floorMod(nowMillis, MINUTE_MILLIS) - END_MINUTES * MINUTE_MILLIS

    private fun medianPerMinute(heartRate: List<WearLinkProtocol.HeartRateSample>, newest: Long): Map<Long, Int> = heartRate
        .groupBy { it.epochMillis - Math.floorMod(it.epochMillis, MINUTE_MILLIS) }
        .filterKeys { it <= newest }
        .mapValues { (_, samples) -> samples.map { it.bpm }.sorted()[samples.size / 2] }

    /**
     * A ride, as the proposal has it: the heart rate up while the steps stay low. A minute of a ride has fewer
     * than [DIP_FLOOR] steps and a median heart rate of at least [ridingBpm], the lower bound of zone 2 (the
     * ACSM's light intensity, from the wearer's maximum and resting heart rate), so an easy ride counts too;
     * sitting or a drive stays under it. A minute without a heart rate
     * sample is no minute of a ride, so power save, with a sample every ten minutes, sees none. Up to [RIDE_MAX_STOP_MINUTES] minutes that
     * miss (a stop at a light, with fewer than [DIP_FLOOR] steps) do not break it if a minute of the ride lies before it. Indoors and outdoors
     * look the same here; the offer is a ride, recorded without GPS.
     */
    fun detectRide(
        steps: List<WearLinkProtocol.StepMinute>,
        heartRate: List<WearLinkProtocol.HeartRateSample>,
        nowMillis: Long,
        ridingBpm: Int,
        movement: List<MovementMinute> = emptyList(),
    ): Detection? {
        val newest = nowMillis - Math.floorMod(nowMillis, MINUTE_MILLIS) - MINUTE_MILLIS
        val stepsBy = steps.filter { it.epochMillis <= newest }.associate { it.epochMillis to it.steps }
        val bpmBy = medianPerMinute(heartRate, newest)
        val kindBy = kinds(movement, newest)
        fun standing(minute: Long) = (stepsBy[minute] ?: 0) < DIP_FLOOR && !kindBy[minute].onFoot()
        val still = still(movement)
        fun riding(minute: Long): Boolean {
            if (minute in still) return false
            val floor = if (kindBy[minute] == MovementRhythm.Kind.RIDE) ridingBpm - RIDE_SHAKE_BPM_ALLOWANCE else ridingBpm
            return (bpmBy[minute] ?: 0) >= floor && standing(minute)
        }

        val last = (0..MAX_IDLE_MINUTES).map { newest - it * MINUTE_MILLIS }.firstOrNull(::riding) ?: return null
        // A longer stop only where the movement backs it: on the heart rate alone, one raised minute in four
        // would pass for a ride (a sauna, a fever).
        val maxStop = if (movement.isEmpty()) 1 else RIDE_MAX_STOP_MINUTES
        var first = last
        var minute = last
        while (true) {
            val before = minute - MINUTE_MILLIS
            when {
                riding(before) -> first = before
                // A stop at a light is standing still: the minutes that miss have few steps, and a ride lies on both sides.
                standing(before) && (1..maxStop).any { stop ->
                    (0 until stop).all { standing(before - it * MINUTE_MILLIS) } && riding(before - stop * MINUTE_MILLIS)
                } -> Unit
                else -> break
            }
            minute = before
        }
        val minutes = ((last - first) / MINUTE_MILLIS).toInt() + 1
        val span = first..last step MINUTE_MILLIS
        val backed = span.count { kindBy[it] == MovementRhythm.Kind.RIDE } >= RIDE_BACKED_SHARE * minutes
        if (minutes < if (backed) RIDE_BACKED_MINUTES else MIN_MINUTES) return null
        val rates = span.filter(::riding).map { bpmBy.getValue(it) }.sorted()
        return Detection(WorkoutSport.BIKING, first, minutes, span.sumOf { stepsBy[it] ?: 0 }, rates[rates.size / 2])
    }
}
