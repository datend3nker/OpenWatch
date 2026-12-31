package tech.mmarca.openwatch.wear.workout

import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.geo.haversineMeters
import tech.mmarca.openwatch.wearlink.WorkoutSport
import tech.mmarca.healthcalculations.insights.AscentCredit
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutLines
import tech.mmarca.openwatch.wearlink.WorkoutMetrics

/** One position from the GPS. Speed, altitude and accuracy are null when the fix has none. */
data class WorkoutFix(
    val epochMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeMetres: Double? = null,
    val accuracyMetres: Double? = null,
    val speedMetresPerSecond: Double? = null,
)

/** What a screen shows of a running workout, as of one moment. */
data class WorkoutSnapshot(
    /** Time without pauses. */
    val activeSeconds: Long,
    val paused: Boolean,
    val distanceMetres: Int?,
    /** Smoothed speed now; null without a recent fix. */
    val speedMetresPerSecond: Double?,
    /** Distance over active time since the start. */
    val averageSpeedMetresPerSecond: Double?,
    val steps: Int?,
    val cadenceStepsPerMinute: Int?,
    val ascentMetres: Int?,
    val floors: Int?,
    val heartRateBpm: Int?,
    val averageHeartRateBpm: Int?,
    val maxHeartRateBpm: Int?,
    /** True for a GPS sport that has no usable fix yet. */
    val waitingForFix: Boolean,
    /** The arm has rested for a minute or more with the workout running, and the heart rate shows a fall; null otherwise. */
    val rest: RestRecovery? = null,
    /** The workout is paused because the wearer stopped ([AutoPause]), not by a tap. */
    val autoPaused: Boolean = false,
    /** Energy above rest so far, kcal, where the recorder estimated it for a calorie goal; the tracker leaves it null. */
    val activeKcal: Double? = null,
    /**
     * The highest speed any accepted fix gave, in m/s; null without a fix. Not smoothed: with sparse fixes ([GpsSaver])
     * it is a lower bound, since a peak between two fixes is not seen.
     */
    val maxSpeedMetresPerSecond: Double? = null,
    /** Metres descended by the barometer ([DescentMeter]); null without a reading or for a sport without height. */
    val descentMetres: Int? = null,
    /** The workout records in the GPS saving mode ([GpsSaver]): distance and average speed read low. */
    val gpsSaver: Boolean = false,
    /** A sport with a route recorded without location (the wearer chose it, or the watch has no receiver): no speed, distance or route. */
    val gpsOff: Boolean = false,
    /** The last accepted fix's altitude, whole metres; null without a fix or without an altitude on it. */
    val altitudeMetres: Int? = null,
)

/**
 * The arithmetic of one workout: pauses, distance and route from GPS fixes,
 * steps, height climbed and heart rate. Pure, so it is testable off the
 * watch; [WorkoutRecorder] feeds it from the sensors.
 *
 * Distance adds up only between fixes that are accurate enough, that imply
 * a speed the sport can reach, and that moved at least as far as the fix's
 * own error, so a standing wearer does not gain metres. A fix after a pause
 * only sets a new starting point. Height climbed comes from the barometer's
 * minutes ([AscentMinuteCounter]); on foot it counts only with steps around
 * it, like all-day ascent ([AscentCredit]).
 *
 * A run or a ride with a route pauses by itself when the wearer stops and
 * goes on when they move ([AutoPause], [autoPauseStep]); a pause the wearer
 * made is never undone. The accelerometer tells when the arm came to rest
 * ([RestDetector]): a minute of rest before the stop already holds the heart
 * rate recovery ([restRecovery]). A workout started back in time, from a
 * walk or run the watch saw in its step minutes, takes what the watch kept
 * since its start ([credit]).
 */
class WorkoutTracker(
    val sport: WorkoutSport,
    val startMillis: Long,
    /** False when the wearer declined location: the workout then has no route or distance. */
    val useGps: Boolean = sport.gps,
    /** False when the wearer switched auto-pause off; it also needs a sport that pauses by itself and the GPS. */
    useAutoPause: Boolean = true,
    /** The GPS saving mode ([GpsSaver]): no route is kept, no auto-pause, a speed is current for longer. Needs [useGps]. */
    val gpsSaver: Boolean = false,
) {
    /** Not on snow: the height gained there is the lift's. */
    private val countsAscent = sport.elevation && !sport.savesGps

    private val pauses = ArrayList<WearLinkWorkout.Pause>()
    private var pausedSince: Long? = null

    private var anchor: WorkoutFix? = null
    private var counted: WorkoutFix? = null
    private var lastKept: WorkoutFix? = null
    private var distance = 0.0
    private var hadFix = false
    private var speed: Double? = null
    private var speedAt = 0L
    private val points = ArrayList<WearLinkWorkout.RoutePoint>()
    private var topSpeed: Double? = null
    private val descent = DescentMeter()

    private var stepBaseline: Long? = null
    private var stepBaselineStale = false
    private var lastStepTotal = 0L
    private var steps = 0

    /** Steps taken before the workout was started, from [credit]: the counter's own count goes on top of them. */
    private var creditedSteps = 0
    private val stepsByMinute = HashMap<Long, Int>()
    private val ascentByMinute = HashMap<Long, Int>()

    private var hrSum = 0L
    private var hrCount = 0
    private var hrMax = 0
    private var hrNow: Int? = null
    private var hrNowAt = 0L

    private val rest = RestDetector()

    /** The last [REST_LOOKBACK_MILLIS] of heart rate, where a rest's recovery is read. */
    private val recentBeats = ArrayDeque<WorkoutMetrics.Beat>()

    private val autoPause = if (useAutoPause && useGps && !gpsSaver && AutoPause.appliesTo(sport)) AutoPause(sport) else null

    /** True while the pause in force is [autoPause]'s. */
    private var autoPaused = false

    val isPaused: Boolean get() = pausedSince != null

    val route: List<WearLinkWorkout.RoutePoint> get() = points

    fun pauseList(): List<WearLinkWorkout.Pause> = pauses.toList()

    fun pause(now: Long) {
        autoPaused = false
        if (pausedSince == null) {
            pausedSince = now.coerceAtLeast(startMillis)
            descent.rebase()
        }
    }

    /**
     * Pauses or goes on by itself where the sport allows it and the GPS shows the wearer
     * stopped or moving again. True when the state changed. A pause the wearer made is
     * never undone here, and one this made ends with a tap like any other.
     */
    fun autoPauseStep(now: Long): Boolean {
        val auto = autoPause ?: return false
        if (isPaused && !autoPaused) return false
        when (auto.verdict(now, pausedByThis = autoPaused)) {
            AutoPause.Verdict.PAUSE -> {
                // The fix's GPS time can lie before the last pause ended; a pause never starts inside it.
                pause(maxOf(auto.pauseAt ?: now, pauses.lastOrNull()?.endMillis ?: startMillis))
                autoPaused = true
            }
            AutoPause.Verdict.RESUME -> {
                resume(now)
                auto.restart(now)
            }
            null -> return false
        }
        return true
    }

    fun resume(now: Long) {
        autoPaused = false
        val since = pausedSince ?: return
        pausedSince = null
        autoPause?.holdUntilMoving()
        // The first fix after a pause only sets the new starting point.
        anchor = null
        if (now > since && pauses.size < WearLinkWorkoutLines.MAX_PAUSES) pauses += WearLinkWorkout.Pause(since, now)
    }

    /** Milliseconds between the start and [now] without the pauses. */
    fun activeMillis(now: Long): Long {
        val closed = pauses.sumOf { it.endMillis - it.startMillis }
        val open = pausedSince?.let { (now - it).coerceAtLeast(0) } ?: 0L
        return (now - startMillis - closed - open).coerceAtLeast(0)
    }

    /**
     * Takes one fix. Returns the route point to store, or null when the fix
     * is dropped or only counted. A paused workout drops every fix.
     */
    fun onFix(fix: WorkoutFix): WearLinkWorkout.RoutePoint? {
        // The speed of a fix tells a stop from a run even while paused, so it is read before anything is dropped.
        if (fix.epochMillis >= startMillis) autoPause?.onFix(fix)
        if (!useGps || isPaused || fix.epochMillis < startMillis) return null
        val accuracy = fix.accuracyMetres
        if (accuracy != null && accuracy > MAX_ACCURACY_METRES) return null
        hadFix = true
        val last = anchor
        if (last == null) {
            anchor = fix
            counted = fix
            noteTop(fix, null)
            return keep(fix)
        }
        val seconds = (fix.epochMillis - last.epochMillis) / 1000.0
        if (seconds <= 0.0) return null
        val metres = distanceBetween(last, fix)
        val implied = metres / seconds
        if (implied > maxSpeed()) {
            // A long gap with a far jump is a lost signal, not a sprint: start over from here.
            if (seconds > RESET_AFTER_SECONDS) anchor = fix
            return null
        }
        if (gpsSaver && isJump(last, fix, implied)) return null
        val jitter = maxOf(MIN_STEP_METRES, (accuracy ?: 0.0) / 2)
        if (metres < jitter) return null
        distance += metres
        anchor = fix
        counted = fix
        noteSpeed(fix, implied)
        noteTop(fix, implied)
        return keep(fix)
    }

    /** Whether [onFix] counted [fix] towards the distance, whether or not it left a route point. */
    fun accepted(fix: WorkoutFix): Boolean = counted === fix

    /** The highest speed so far: the fix's own speed where it has a usable one, else the one between two fixes. Never smoothed. */
    private fun noteTop(fix: WorkoutFix, derived: Double?) {
        // A reported speed counts only where the movement between the fixes bears it out: one bad fix
        // would otherwise stand for the whole workout.
        val moved = derived ?: return
        val seen = fix.speedMetresPerSecond?.takeIf { it >= 0.0 && it <= maxSpeed() && it <= moved * TOP_FACTOR + TOP_MARGIN } ?: moved
        if (seen > (topSpeed ?: 0.0)) topSpeed = seen
    }

    /**
     * A fix far from the last one that neither of the two receiver speeds explains. Over ten seconds
     * the sport's speed limit alone lets a jump of hundreds of metres through.
     */
    private fun isJump(last: WorkoutFix, fix: WorkoutFix, implied: Double): Boolean {
        val reported = listOfNotNull(last.speedMetresPerSecond, fix.speedMetresPerSecond).maxOrNull() ?: return false
        return implied > reported * JUMP_FACTOR + JUMP_MARGIN
    }

    /** A barometer reading, for the metres descended. */
    fun onPressure(epochMillis: Long, hectopascals: Float) {
        if (!isPaused) descent.onPressure(epochMillis, hectopascals)
    }

    private fun noteSpeed(fix: WorkoutFix, derived: Double) {
        val measured = fix.speedMetresPerSecond?.takeIf { it >= 0.0 && it <= maxSpeed() } ?: derived
        // With a fix every ten seconds an average over the last ones lags by half a minute.
        speed = if (gpsSaver) measured else speed?.let { it * 0.6 + measured * 0.4 } ?: measured
        speedAt = fix.epochMillis
    }

    /**
     * The point to store for [fix], or null when it is too close to the last
     * one. Every point is stored, however long the workout: the gap rules hold
     * a day to [MAX_STORED_POINTS], and the route is thinned to what the link
     * carries when it is read ([thinned]), so a long workout keeps its end.
     */
    private fun keep(fix: WorkoutFix): WearLinkWorkout.RoutePoint? {
        if (!GpsSaver.keepsRoute(gpsSaver) || points.size >= MAX_STORED_POINTS) return null
        val before = lastKept
        if (before != null) {
            val gap = fix.epochMillis - before.epochMillis
            if (gap < MIN_POINT_GAP_MILLIS) return null
            if (gap < MAX_POINT_GAP_MILLIS && distanceBetween(before, fix) < MIN_POINT_DISTANCE_METRES) return null
        }
        lastKept = fix
        return WearLinkWorkout.RoutePoint(
            epochMillis = fix.epochMillis,
            latitudeE7 = (fix.latitude * 1e7).roundToInt(),
            longitudeE7 = (fix.longitude * 1e7).roundToInt(),
            altitudeDecimetres = fix.altitudeMetres?.let { (it * 10).roundToInt() },
            accuracyDecimetres = fix.accuracyMetres?.let { (it * 10).roundToInt().coerceAtLeast(0) },
        ).also { points += it }
    }

    /** Adopts a point that was stored before a restart, so the route stays whole. */
    fun restorePoint(point: WearLinkWorkout.RoutePoint) {
        if (points.size < MAX_STORED_POINTS) points += point
    }

    /**
     * The step counter's running total at [epochMillis]. The first reading is the baseline.
     * A reading stamped before the start is the sensor's cached value from before the workout:
     * it can be a baseline, never a gain. The first fresh reading after it replaces it, because
     * the steps in between are not known to belong to the workout. While paused the baseline
     * moves with the counter, so steps taken in a pause are not credited on resume.
     */
    fun onStepTotal(epochMillis: Long, total: Long) {
        val base = stepBaseline
        val stale = epochMillis < startMillis
        val last = lastStepTotal
        lastStepTotal = total
        if (base == null || (stepBaselineStale && !stale)) {
            stepBaseline = total
            stepBaselineStale = stale
            return
        }
        if (stale) {
            if (stepBaselineStale) stepBaseline = total
            return
        }
        if (isPaused) {
            if (total >= last) stepBaseline = base + (total - last)
            return
        }
        if (total < base) return
        val now = ((total - base).toInt() + creditedSteps).coerceAtMost(WearLinkWorkoutLines.MAX_STEPS)
        val delta = now - steps
        if (delta <= 0) return
        steps = now
        stepsByMinute.merge(minuteOf(epochMillis), delta, Int::plus)
    }

    /** A minute of ascent from [AscentMinuteCounter]: the row's value replaces the minute's earlier one. */
    fun onAscentMinute(row: WearLinkProtocol.AscentMinute) {
        if (isPaused || row.epochMillis + MINUTE_MILLIS <= startMillis) return
        ascentByMinute[row.epochMillis] = row.decimetres
    }

    /**
     * Takes what the watch kept before a workout that began in the past: the step minutes and
     * the heart rate readings since the start. The step counter's own count starts when the
     * workout is started, so these minutes do not overlap it.
     */
    fun credit(stepRows: List<WearLinkProtocol.StepMinute>, beats: List<WorkoutMetrics.Beat>) {
        for (row in stepRows) {
            if (row.epochMillis + MINUTE_MILLIS <= startMillis || row.steps <= 0) continue
            steps = (steps + row.steps).coerceAtMost(WearLinkWorkoutLines.MAX_STEPS)
            creditedSteps += row.steps
            stepsByMinute.merge(row.epochMillis, row.steps, Int::plus)
        }
        for (beat in beats.sortedBy { it.epochMillis }) onHeartRate(beat.epochMillis, beat.bpm)
    }

    /** One accelerometer reading's magnitude, m/s²: whether the arm rests. */
    fun onAcceleration(epochMillis: Long, magnitude: Double) = rest.onAcceleration(epochMillis, magnitude)

    /**
     * The rest at the end of the workout, if the arm has been still for a minute and the heart
     * rate shows a fall from the peak before it ([WorkoutMetrics.recovery]); only the last
     * [REST_LOOKBACK_MILLIS] of readings are kept, so a rest that began longer ago has none.
     */
    fun restRecovery(now: Long): RestRecovery? {
        val start = rest.restStartMillis(now) ?: return null
        val reading = WorkoutMetrics.recovery(recentBeats.toList(), start)
        val peak = reading.peakBpm ?: return null
        return RestRecovery(start, peak, reading.oneMinuteBpm, reading.twoMinutesBpm)
    }

    fun onHeartRate(epochMillis: Long, bpm: Int) {
        recentBeats.addLast(WorkoutMetrics.Beat(epochMillis, bpm))
        while (recentBeats.first().epochMillis < epochMillis - REST_LOOKBACK_MILLIS) recentBeats.removeFirst()
        hrNow = bpm
        hrNowAt = epochMillis
        if (isPaused) return
        hrSum += bpm
        hrCount++
        if (bpm > hrMax) hrMax = bpm
    }

    /** Height climbed that counts, in decimetres. On foot a minute counts with the steps around it. */
    fun ascentDecimetres(): Int = ascentByMinute.entries.sumOf { (minute, decimetres) ->
        if (sport.steps) {
            val walked = (stepsByMinute[minute - MINUTE_MILLIS] ?: 0) + (stepsByMinute[minute] ?: 0)
            (AscentCredit.creditedMetres(decimetres / 10.0, walked) * 10).roundToInt()
        } else {
            decimetres
        }
    }

    fun snapshot(now: Long): WorkoutSnapshot {
        val activeMillis = activeMillis(now)
        val activeSeconds = activeMillis / 1000
        val gps = useGps
        val metres = distance.roundToInt()
        val recentSpeed = speed?.takeIf { !isPaused && now - speedAt <= (if (gpsSaver) GpsSaver.SPEED_STALE_MILLIS else SPEED_STALE_MILLIS) }
        val ascent = ascentDecimetres()
        return WorkoutSnapshot(
            activeSeconds = activeSeconds,
            paused = isPaused,
            distanceMetres = metres.takeIf { gps && hadFix },
            speedMetresPerSecond = recentSpeed.takeIf { gps },
            averageSpeedMetresPerSecond = (distance / activeSeconds).takeIf { gps && hadFix && activeSeconds > 0 },
            steps = steps.takeIf { sport.steps && stepBaseline != null },
            cadenceStepsPerMinute = if (sport.steps && activeSeconds >= MIN_CADENCE_SECONDS && steps > 0) {
                (steps * 60.0 / activeSeconds).roundToInt()
            } else {
                null
            },
            ascentMetres = (ascent / 10.0).roundToInt().takeIf { countsAscent && ascentByMinute.isNotEmpty() },
            floors = (ascent / 10.0 / AscentCredit.METRES_PER_FLOOR).roundToInt().takeIf { sport.floors && ascentByMinute.isNotEmpty() },
            heartRateBpm = hrNow?.takeIf { now - hrNowAt <= HEART_RATE_STALE_MILLIS },
            averageHeartRateBpm = if (hrCount > 0) (hrSum.toDouble() / hrCount).roundToInt() else null,
            maxHeartRateBpm = hrMax.takeIf { hrCount > 0 },
            waitingForFix = gps && !hadFix,
            rest = restRecovery(now),
            autoPaused = autoPaused,
            maxSpeedMetresPerSecond = topSpeed.takeIf { gps && hadFix },
            descentMetres = descent.metres.takeIf { sport.elevation && descent.hasReadings },
            gpsSaver = gps && gpsSaver,
            gpsOff = sport.gps && !gps,
            altitudeMetres = anchor?.altitudeMetres?.takeIf { gps && hadFix }?.roundToInt(),
        )
    }

    /**
     * The finished workout as the wire carries it, ending at [requestedEndMillis]. An open pause ends there.
     * The phone refuses a workout longer than [WearLinkWorkoutLines.MAX_DURATION_MILLIS], so the end is
     * cut to that, and the pauses and route points after it go.
     */
    fun finish(requestedEndMillis: Long): WearLinkWorkout {
        val endMillis = limitedEnd(startMillis, requestedEndMillis)
        resume(endMillis)
        val gps = useGps && hadFix
        return WearLinkWorkout(
            startMillis = startMillis,
            endMillis = endMillis,
            exerciseType = sport.exerciseType,
            steps = steps.takeIf { sport.steps && stepBaseline != null },
            distanceMetres = distance.roundToInt().coerceAtMost(WearLinkWorkoutLines.MAX_DISTANCE_METRES).takeIf { gps },
            ascentDecimetres = ascentDecimetres().coerceAtMost(WearLinkWorkoutLines.MAX_ASCENT_DECIMETRES)
                .takeIf { countsAscent && ascentByMinute.isNotEmpty() },
            pauses = clipPauses(pauses, endMillis),
            route = thinned(points.filter { it.epochMillis <= endMillis }),
            sportId = sport.headerId,
        )
    }

    /** The state a restart needs; see [WorkoutCheckpoint]. */
    fun checkpoint(now: Long): WorkoutCheckpoint = WorkoutCheckpoint(
        sportId = sport.id,
        startMillis = startMillis,
        savedMillis = now,
        useGps = useGps,
        distanceMetres = distance.roundToInt().takeIf { hadFix },
        steps = steps.takeIf { stepBaseline != null },
        ascentDecimetres = ascentDecimetres().takeIf { ascentByMinute.isNotEmpty() },
        pauses = pauses.toList(),
        pausedSince = pausedSince,
        gpsSaver = useGps && gpsSaver,
    )

    private fun maxSpeed(): Double = when {
        sport.savesGps -> MAX_SPEED_SNOW
        sport == WorkoutSport.BIKING || sport.crossCountry -> MAX_SPEED_BIKE
        else -> MAX_SPEED_FOOT
    }

    private fun minuteOf(epochMillis: Long): Long = epochMillis - Math.floorMod(epochMillis, MINUTE_MILLIS)

    companion object {
        /** A fix less sure than this is not used. */
        const val MAX_ACCURACY_METRES = 30.0

        /** Standing still moves the fix by a few metres; less than this is not a step. */
        const val MIN_STEP_METRES = 3.0

        /** Faster than a sprinter's 12 m/s on foot is a glitch. */
        const val MAX_SPEED_FOOT = 12.0

        /** Faster than 25 m/s (90 km/h) on a bike is a glitch. */
        const val MAX_SPEED_BIKE = 25.0

        /** Faster than 45 m/s (162 km/h) on skis or a board is a glitch; a fast downhill run is well under it. */
        const val MAX_SPEED_SNOW = 45.0

        private const val RESET_AFTER_SECONDS = 60.0
        private const val JUMP_FACTOR = 1.5
        private const val JUMP_MARGIN = 3.0
        // Wider: between two fixes of the saving mode a descent's peak is well above the average.
        private const val TOP_FACTOR = 2.0
        private const val TOP_MARGIN = 5.0
        private const val MIN_POINT_GAP_MILLIS = 5_000L
        private const val MAX_POINT_GAP_MILLIS = 30_000L
        private const val MIN_POINT_DISTANCE_METRES = 3.0
        private const val SPEED_STALE_MILLIS = 10_000L
        private const val HEART_RATE_STALE_MILLIS = 30_000L
        private const val MIN_CADENCE_SECONDS = 20
        private const val MINUTE_MILLIS = 60_000L

        /** How far back a rest's heart rate is kept: a rest that began earlier is no end of the exercise. */
        private const val REST_LOOKBACK_MILLIS = 15 * MINUTE_MILLIS

        /**
         * The most points one workout stores: a day at the shortest gap between
         * two kept points. The store reads a workout's route with this limit.
         */
        const val MAX_STORED_POINTS: Int = (WearLinkWorkoutLines.MAX_DURATION_MILLIS / MIN_POINT_GAP_MILLIS).toInt() + 1

        /**
         * [route] as the link carries it: at most [WearLinkWorkoutLines.MAX_POINTS]
         * points. A longer route keeps every second point, and again until it
         * fits, so it covers the whole workout at an even, coarser spacing
         * instead of losing its end; the last point always stays.
         */
        fun thinned(route: List<WearLinkWorkout.RoutePoint>, max: Int = WearLinkWorkoutLines.MAX_POINTS): List<WearLinkWorkout.RoutePoint> {
            var kept = route
            while (kept.size > max && kept.size > 2) {
                val last = kept.lastIndex
                kept = kept.filterIndexed { index, _ -> index % 2 == 0 || index == last }
            }
            return kept
        }

        /** [endMillis], but no later than the longest workout the link carries. */
        fun limitedEnd(startMillis: Long, endMillis: Long): Long =
            minOf(endMillis, startMillis + WearLinkWorkoutLines.MAX_DURATION_MILLIS)

        /** The pauses that begin before [endMillis], the last one cut to end there. */
        fun clipPauses(pauses: List<WearLinkWorkout.Pause>, endMillis: Long): List<WearLinkWorkout.Pause> =
            pauses.filter { it.startMillis < endMillis }.map { it.copy(endMillis = minOf(it.endMillis, endMillis)) }

        /** Great-circle distance in metres: health-calculations' haversine, as the splits' and the phone's. */
        fun distanceBetween(a: WorkoutFix, b: WorkoutFix): Double =
            haversineMeters(a.latitude, a.longitude, b.latitude, b.longitude)
    }
}
