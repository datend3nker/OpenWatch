package tech.mmarca.openwatch.wear.workout

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import java.time.Instant
import java.time.ZoneId
import kotlin.math.sqrt
import tech.mmarca.openwatch.wearlink.WorkoutSport
import tech.mmarca.healthcalculations.insights.WorkoutEnergyResult
import tech.mmarca.healthcalculations.insights.estimateWorkoutEnergy
import tech.mmarca.openwatch.wear.AscentMinuteCounter
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.MetricStore
import tech.mmarca.openwatch.wear.SensorTime
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.WearMetrics
import tech.mmarca.openwatch.wear.sources.SweatLossSource
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wear.haptics.hapticCueForWorkoutEnd
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutLines
import tech.mmarca.openwatch.wearlink.WorkoutMetrics

/**
 * Records one workout at a time inside `WearAppService`: GPS from the
 * platform `LocationManager`, the step counter and the barometer, with the
 * heart rate fed in by the service. [WorkoutTracker] does the arithmetic and
 * [WorkoutStore] keeps the result. No Health Services and no Google Play
 * services. Every sensor callback runs on the recorder's own thread.
 *
 * A partial wake lock is held while a workout runs, so the GPS and the
 * sensors keep delivering with the screen off. It is taken for
 * [WAKE_LOCK_MILLIS] and renewed by the recorder's once-a-second tick, so a
 * recorder thread that stopped ticking lets it lapse within ten minutes
 * instead of holding the processor until the process ends. A checkpoint every
 * [CHECKPOINT_MILLIS] lets [recoverInterrupted] save a workout whose app was
 * killed. Not yet verified on a watch.
 *
 * After a stop the wearer asked to measure it on, the heart rate recovery
 * runs for [RECOVERY_MILLIS]: [isRecovering] keeps the heart rate live
 * (`RecorderPlan`), the live value reaches the state, and the falls after one
 * and two minutes are worked out from the stored readings
 * ([WorkoutMetrics.recovery]). A stop after a minute of rest
 * ([RecoveryAtStop.FROM_REST], which [RecoveryPlan] chose) needs no two
 * minutes: the falls from the moment the arm came to rest are in the store
 * already, and are worked out at the stop. The workout itself is saved at
 * the stop; a recovery the service loses meanwhile is lost, the workout is not.
 *
 * The accelerometer runs beside the sleep minutes' own listener, at their
 * five readings a second, so the shared sensor runs no faster; while it is
 * registered without batching, the sleep minutes' readings come unbatched
 * too, which costs nothing more while the workout's wake lock holds the
 * processor. A run or a ride with a route pauses and goes on by itself
 * ([WorkoutTracker.autoPauseStep], with the `auto_pause` setting), with a
 * buzz each time. A workout started back in time, from a walk or run the
 * watch saw ([ActivityDetectionMonitor]), is credited with the steps and the
 * heart rate the store kept since its start ([WorkoutTracker.credit]).
 */
class WorkoutRecorder internal constructor(
    private val context: Context,
    private val metricStore: MetricStore,
    private val state: WorkoutState,
    private val debug: DebugProtocol,
    /** The settings: the body profile and the resting heart rate the recovery is judged with. Off the main thread. */
    private val settings: () -> WatchPreferences,
    /** A run's or a walk's sweat loss estimate, where the watch has one ([WorkoutSweatLoss]). */
    sweatLossSource: SweatLossSource? = null,
    /** Called on the main thread when a workout starts or ends, so the service can adjust itself. */
    private val onActiveChange: () -> Unit,
) : SensorEventListener, LocationListener {

    private val store = WorkoutStore(MetricStoreWorkoutRows(metricStore))
    private val analysis = SportAnalysisJob(metricStore, store, debug)
    private val sweatLoss = WorkoutSweatLoss(sweatLossSource, store, debug)
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val locations = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val mainHandler = Handler(context.mainLooper)

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var tracker: WorkoutTracker? = null

    /** The running workout records in the GPS saving mode ([GpsSaver]). */
    private var gpsSaver = false

    /** Whether the watch's own GPS is read while the phone may give its positions; recorder thread. */
    private var phoneGps = PhoneGpsSwitch(0)
    private var lowBattery = LowBatteryWarning()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeLockRenewedAt = 0L
    private var ascent: AscentMinuteCounter? = null
    private var lastCheckpointAt = 0L
    private val gpsAccess = GpsAccess(context)
    private var gpsProblem: GpsProblem? = null
    private var gpsCheckedAt = 0L
    private var motionLog: MotionLog? = null
    private var goalWatch: GoalWatch? = null
    private var zoneGuard: ZoneGuard? = null

    /** A pace goal's average pace, held within [GoalStageView.PACE_TOLERANCE_SECONDS] like a plan step's. */
    private var goalPaceGuard: PaceGuard? = null

    /** The warning buzzes of every guard share one minute's rate limit; a stage's own start cue is not one. */
    private var nudges = NudgeLimiter()

    private fun nudge(cue: HapticCue, now: Long) {
        if (nudges.allow(now)) Haptics.play(context, cue)
    }
    private var goal: WorkoutGoal = WorkoutGoal.Open

    /** Energy above rest so far, by health-calculations' one estimate; null without a body weight in the settings. */
    private fun activeKcalOf(snapshot: WorkoutSnapshot): Double? {
        val sport = tracker?.sport ?: return null
        val result = estimateWorkoutEnergy(
            exerciseType = sport.exerciseType,
            durationMinutes = snapshot.activeSeconds / 60.0,
            meanHeartRateBpm = snapshot.averageHeartRateBpm?.toDouble(),
            profile = settings().bodyProfile(),
            today = java.time.LocalDate.now(),
            distanceMeters = snapshot.distanceMetres?.takeIf { it > 0 }?.toDouble(),
        )
        return (WorkoutMetrics.forSport(sport.exerciseType, result) as? WorkoutEnergyResult.Estimate)?.activeKcal
    }
    private var intervalGoal: WorkoutGoal.Interval? = null
    private var lastPhase: WorkoutGoal.Interval.Phase? = null
    private var stepsTracker: StepsTracker? = null
    private var shadowRun: ShadowRun? = null
    private var lastStepIndex = -1
    private var paceGuard: PaceGuard? = null

    /** The heart rate range of the plan's step the wearer is on, held under [ZoneGuard]'s rule. */
    private var stepHeartGuard: ZoneGuard? = null

    private fun zoneGuardFor(goal: WorkoutGoal.Zone, prefs: WatchPreferences): ZoneGuard? {
        val basis = prefs.zoneBasis() ?: return null
        val band = GoalStageView.zoneBand(basis, goal.zone) ?: return null
        return ZoneGuard(band.first, band.last)
    }

    @Volatile
    var isActive: Boolean = false
        private set

    /** True for the two minutes of a heart rate recovery after a stop: the heart rate stays live. */
    @Volatile
    var isRecovering: Boolean = false
        private set

    private var recoveryLock: PowerManager.WakeLock? = null
    private val recoveryEnd = Runnable { finishRecovery() }

    /** True while the running workout reads the GPS: the service then holds the location foreground type. */
    @Volatile
    var usesGps: Boolean = false
        private set

    /**
     * Starts [sport]. [useGps] is false when the wearer did not allow location. A [startMillis]
     * in the past begins it then, at most [MAX_CREDIT_MILLIS] back: a walk or run the watch saw.
     * False if one is already running. [gpsSaver] is the wearer's choice of the saving mode on the start
     * screen ([GpsSaver.chosen]); null follows the sport and the setting.
     */
    fun start(sport: WorkoutSport, useGps: Boolean, startMillis: Long? = null, goal: WorkoutGoal = WorkoutGoal.Open, gpsSaver: Boolean? = null): Boolean {
        if (isActive) return false
        // A new workout ends a recovery still running: its two minutes are no longer a rest.
        cancelRecovery()
        isActive = true
        usesGps = useGps && sport.gps
        val worker = HandlerThread("WorkoutRecorder").apply { start() }
        val h = Handler(worker.looper)
        thread = worker
        handler = h
        val now = System.currentTimeMillis()
        val begin = startMillis?.coerceIn(now - MAX_CREDIT_MILLIS, now) ?: now
        val prefs = settings()
        // A distance or a pace is judged by the second it is reached: every fix, unless the start screen says otherwise.
        val judged = goal is WorkoutGoal.Distance || goal is WorkoutGoal.Pace
        this.gpsSaver = usesGps && GpsSaver.chosen(sport, prefs.gpsSaver && !judged, gpsSaver)
        lowBattery = LowBatteryWarning()
        val t = WorkoutTracker(sport, begin, usesGps, useAutoPause = prefs.autoPause, gpsSaver = this.gpsSaver)
        tracker = t
        phoneGps = PhoneGpsSwitch(now)
        zoneGuard = (goal as? WorkoutGoal.Zone)?.let { zoneGuardFor(it, prefs) }
        // A goal this watch cannot measure (a distance without GPS, energy without a weight, a zone without a
        // maximum) is dropped: it would only be saved as missed. A start from the phone can carry any.
        val kept = goal.takeIf {
            when (it) {
                is WorkoutGoal.Distance, is WorkoutGoal.Pace, is WorkoutGoal.Shadow -> usesGps
                // A pace needs a speed, and a distance a fix: a plan with either waits on the GPS.
                is WorkoutGoal.Steps -> usesGps || it.steps.none { step -> step.byDistance || step.hasPace }
                is WorkoutGoal.Calories -> prefs.bodyProfile().weightKg != null
                is WorkoutGoal.Zone -> zoneGuard != null
                else -> true
            }
        } ?: WorkoutGoal.Open
        goalWatch = GoalWatch(kept)
        this.goal = kept
        lastPhase = null
        intervalGoal = kept as? WorkoutGoal.Interval
        stepsTracker = (kept as? WorkoutGoal.Steps)?.let(::StepsTracker)
        shadowRun = (kept as? WorkoutGoal.Shadow)?.let { ShadowRun(it.reference, prefs.bodyProfile().weightKg.takeIf { sport == WorkoutSport.RUNNING }) }
        nudges = NudgeLimiter()
        goalPaceGuard = (kept as? WorkoutGoal.Pace)?.let {
            val target = (it.seconds * 1000.0 / it.metres).toInt()
            PaceGuard(target - GoalStageView.PACE_TOLERANCE_SECONDS, target + GoalStageView.PACE_TOLERANCE_SECONDS)
        }
        lastStepIndex = -1
        paceGuard = null
        stepHeartGuard = null
        ascent = AscentMinuteCounter(null)
        wakeLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
            // Not counted: each renewal moves the one timeout on, and one release ends it.
            .apply { setReferenceCounted(false) }
            .apply { acquire(WAKE_LOCK_MILLIS) }
        wakeLockRenewedAt = now
        // The first check waits for the service to take the location type, which it does on this start.
        gpsProblem = null
        gpsCheckedAt = now
        debug.event("Workout", "start", "sport" to sport.id, "gps" to usesGps, "backMs" to now - begin)
        h.post { registerSensors(sport, now) }
        // A detected workout begins in the past: the estimate would start late and miss what came before.
        if (startMillis == null) h.post { sweatLoss.start(sport, settings()) }
        // After the registration, which may replace the tracker, and before its first reading: the counter's steps go on top.
        if (begin < now - CREDIT_AFTER_MILLIS) h.post { tracker?.let { creditEarlier(it, now) } }
        h.post(tick)
        state.update { WorkoutUiState(sport = sport, running = true, snapshot = t.snapshot(now), gps = usesGps, startMillis = begin, goal = kept) }
        onActiveChange()
        return true
    }

    /** A shadow's tick: the standing goes to the screens, a lead lost or taken is felt, and beating its time meets the goal. */
    private fun onShadowTick(update: ShadowRun.Update, now: Long) {
        state.update { it.copy(shadow = update.status) }
        when (update.cue) {
            // Told once per change of lead, so not held back by the warnings' limiter.
            ShadowRun.Cue.LOST_LEAD -> Haptics.play(context, HapticCue.ZONE_LOW)
            ShadowRun.Cue.TOOK_LEAD -> Haptics.play(context, HapticCue.DOUBLE_PULSE)
            null -> Unit
        }
        if (update.status.finished && update.status.leadSeconds >= 0 && goalWatch?.reach() == true) {
            state.update { it.copy(goalReached = true) }
            Haptics.play(context, HapticCue.GOAL_REACHED)
        }
    }

    /** A plan's tick: the step the wearer is on goes to the screens, a new one is felt, and a pace or a heart rate off its range is nudged. */
    private fun onStepsTick(position: StepsTracker.Position, snapshot: WorkoutSnapshot, now: Long) {
        state.update { it.copy(steps = position) }
        if (position.done) {
            paceGuard = null
            stepHeartGuard = null
            if (goalWatch?.reach() == true) {
                state.update { it.copy(goalReached = true) }
                Haptics.play(context, HapticCue.GOAL_REACHED)
            }
            return
        }
        val step = position.step ?: return
        if (position.index != lastStepIndex) {
            lastStepIndex = position.index
            paceGuard = step.paceFast?.let { fast -> step.paceSlow?.let { slow -> PaceGuard(fast, slow) } }
            stepHeartGuard = step.hrLow?.let { low -> step.hrHigh?.let { high -> ZoneGuard(low, high) } }
            // A step with a pace or a heart rate to hold is the hard one; the others are easy.
            if (position.index > 0) Haptics.play(context, if (step.hasTarget) HapticCue.INTERVAL_WORK else HapticCue.INTERVAL_REST)
        }
        when (stepHeartGuard?.check(now, snapshot.heartRateBpm.takeUnless { snapshot.paused }, snapshot.activeSeconds)) {
            ZoneGuard.Drift.TOO_HIGH -> nudge(HapticCue.ZONE_HIGH, now)
            ZoneGuard.Drift.TOO_LOW -> nudge(HapticCue.ZONE_LOW, now)
            null -> Unit
        }
        // Too fast is "ease off", as a heart rate above its zone; too slow is the low pulse.
        when (paceGuard?.check(now, snapshot.speedMetresPerSecond.takeUnless { snapshot.paused })) {
            PaceGuard.Drift.TOO_FAST -> nudge(HapticCue.ZONE_HIGH, now)
            PaceGuard.Drift.TOO_SLOW -> nudge(HapticCue.ZONE_LOW, now)
            null -> Unit
        }
    }

    fun pause() = post {
        debug.event("Workout", "pause")
        it.pause(System.currentTimeMillis())
        publish(it)
    }

    /**
     * A lap, from the phone: the next step of a running plan (felt at once, as at a step's end), else a marker counted
     * in the workout's state. Nothing while paused: the figures do not move then.
     */
    fun lap() = post {
        val snapshot = it.snapshot(System.currentTimeMillis())
        if (snapshot.paused) return@post
        val tracker = stepsTracker
        if (tracker != null) {
            onStepsTick(tracker.next(snapshot), snapshot, System.currentTimeMillis())
        } else {
            state.update { s -> s.copy(laps = s.laps + 1) }
            Haptics.play(context, HapticCue.PULSE)
        }
    }

    fun resume() = post {
        debug.event("Workout", "resume")
        it.resume(System.currentTimeMillis())
        publish(it)
    }

    fun noteHeartRate(epochMillis: Long, bpm: Int) {
        if (isRecovering) {
            state.update { it.copy(recovery = it.recovery?.copy(bpm = bpm)) }
            return
        }
        post { it.onHeartRate(epochMillis, bpm) }
    }

    /** The start of a kept workout whose header is still to be completed, which the phone is not handed yet. Any thread. */
    fun syncHeldFrom(nowMillis: Long): Long? =
        listOfNotNull(sweatLoss.awaitedStart(nowMillis), analysis.heldFrom).minOrNull()

    /**
     * Ends the workout and saves it; a slip shorter than half a minute is dropped. With
     * [RecoveryAtStop.LIVE] a kept workout's heart rate recovery follows ([RECOVERY_MILLIS]);
     * with [RecoveryAtStop.FROM_REST] it is read from the rest before the stop. With [endMillis]
     * the workout ends there, between its start and now, and not at the stop itself.
     */
    fun stop(recovery: RecoveryAtStop = RecoveryAtStop.NONE, endMillis: Long? = null) {
        val h = handler ?: return
        h.post { finish(recovery, endMillis) }
    }

    /** Saves a workout a killed app left behind. Call once, off the main thread, when no workout runs. */
    fun recoverInterrupted() {
        if (isActive) return
        val saved = store.recover(System.currentTimeMillis())
        if (saved != null) Log.i(TAG, "Saved an interrupted workout")
    }

    /** Stops without saving anything new: the service is going away. The checkpoint stays for [recoverInterrupted]. */
    fun release() {
        cancelRecovery()
        val h = handler ?: return
        h.post { teardown(keepState = true) }
    }

    private fun post(block: (WorkoutTracker) -> Unit) {
        handler?.post { tracker?.let(block) }
    }

    /** What the store kept since a start back in time: its step minutes and its heart rate. Recorder thread. */
    private fun creditEarlier(t: WorkoutTracker, now: Long) {
        try {
            // The minute the start falls in began before it; the tracker takes its part.
            val steps = metricStore.since(WearMetrics.STEPS, t.startMillis - MINUTE_MILLIS, CREDIT_STEP_ROWS, now)
            val beats = metricStore.since(WearMetrics.HEART_RATE, t.startMillis - 1, CREDIT_HEART_RATE_ROWS, now)
                .map { WorkoutMetrics.Beat(it.epochMillis, it.bpm) }
            t.credit(steps, beats)
            debug.event("Workout", "credited", "minutes" to steps.size, "readings" to beats.size)
        } catch (e: RuntimeException) {
            // A store that cannot be read credits nothing; the workout goes on from now.
            Log.w(TAG, "Earlier minutes not credited", e)
        }
        publish(t, now)
    }

    @SuppressLint("MissingPermission")
    private fun registerSensors(sport: WorkoutSport, now: Long) {
        val h = handler ?: return
        if (sport.steps) {
            sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)?.let {
                runCatching { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL, 0, h) }
                    .onSuccess { registered -> if (registered) debug.registered("workoutSteps", it, SensorManager.SENSOR_DELAY_NORMAL, 0) }
                    .onFailure { e -> Log.w(TAG, "Step counter refused", e) }
            }
        }
        // Whether the arm rests, for a recovery read from the rest before the stop.
        sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            if (sensors.registerListener(this, it, ACCELEROMETER_PERIOD_MICROS, 0, h)) {
                debug.registered("workoutAccel", it, ACCELEROMETER_PERIOD_MICROS, 0)
            }
        }
        val prefs = settings()
        // The raw file is kept only where it can be read (a debuggable build); the dynamics read it in any build.
        if (keepsMotion(prefs) || (prefs.runningDynamics && sport in SportAnalysisJob.SPORTS)) {
            // A swim's analysis reads the accelerometer alone: the gyroscope runs only for a run, or for a file kept for study.
            val gyroscope = keepsMotion(prefs) || sport != WorkoutSport.SWIMMING_POOL
            motionLog = MotionLog(context, debug).also {
                if (!it.start(h, tracker?.startMillis ?: now, keepOld = keepsMotion(prefs), gyroscope = gyroscope)) motionLog = null
            }
        }
        if (sport.elevation) {
            sensors.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
                if (sensors.registerListener(this, it, 1_000_000, 0, h)) debug.registered("workoutBarometer", it, 1_000_000, 0)
            }
        }
        if (usesGps) {
            try {
                requestLocation(h)
            } catch (e: SecurityException) {
                // Revoked between the check and now: the workout goes on without a route.
                Log.w(TAG, "Location refused", e)
                usesGps = false
                tracker = tracker?.let { WorkoutTracker(it.sport, it.startMillis, useGps = false) }
                gpsSaver = false
                // Nor with a distance to reach.
                if (goal is WorkoutGoal.Distance || goal is WorkoutGoal.Pace || goal is WorkoutGoal.Steps || goal is WorkoutGoal.Shadow) {
                    goal = WorkoutGoal.Open
                    stepsTracker = null
                    goalPaceGuard = null
                    shadowRun = null
                    goalWatch = GoalWatch(WorkoutGoal.Open)
                    state.update { it.copy(goal = WorkoutGoal.Open) }
                }
            }
        }
        publish(tracker ?: return, now)
    }

    /** Asks for the GPS; a second ask replaces the first. Throws without the grant. */
    @SuppressLint("MissingPermission")
    private fun requestLocation(h: Handler) {
        try {
            locations.requestLocationUpdates(LocationManager.GPS_PROVIDER, GpsSaver.intervalMillis(gpsSaver), 0f, this, h.looper)
            phoneGps.subscribed = true
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "No GPS provider", e)
        }
    }

    /**
     * Whether the GPS can give a position at all ([GpsProblem]), for the screen and the phone to say. Once the
     * app was opened, the updates asked for while Android withheld the location are asked for again.
     */
    private fun checkGps(now: Long) {
        if (!usesGps || !phoneGps.ownGpsOn || now - gpsCheckedAt < GPS_CHECK_MILLIS) return
        gpsCheckedAt = now
        val before = gpsProblem
        val problem = gpsAccess.problem()
        if (problem == before) return
        gpsProblem = problem
        debug.event("Workout", "gps_problem", "problem" to (problem?.name ?: "none"))
        if (before == GpsProblem.NEEDS_APP) {
            handler?.let { h -> runCatching { requestLocation(h) }.onFailure { Log.w(TAG, "Location refused", it) } }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val t = tracker ?: return
            val now = System.currentTimeMillis()
            // The phone refuses a longer workout, so end it here instead of losing it.
            if (now - t.startMillis >= WearLinkWorkoutLines.MAX_DURATION_MILLIS) {
                finish()
                return
            }
            switchGps(now)
            checkGps(now)
            // A new vibration replaces the one still playing, so the battery's waits for a quiet tick.
            var cued = false
            if (t.autoPauseStep(now)) {
                cued = true
                val paused = t.isPaused
                debug.event("Workout", if (paused) "auto_pause" else "auto_resume")
                Haptics.play(context, if (paused) HapticCue.PULSE else HapticCue.DOUBLE_PULSE)
            }
            val published = publish(t, now)
            val snapshot = if (goal is WorkoutGoal.Calories) {
                val kcal = activeKcalOf(published)
                state.update { it.copy(activeKcal = kcal) }
                published.copy(activeKcal = kcal)
            } else {
                published
            }
            if (goalWatch?.reachedAt(snapshot) == true) {
                state.update { it.copy(goalReached = true) }
                Haptics.play(context, HapticCue.GOAL_REACHED)
                cued = true
            }
            intervalGoal?.let { goal ->
                val phase = goal.phaseAt(snapshot.activeSeconds)
                val before = lastPhase
                if (!phase.done && (before == null || before.work != phase.work)) {
                    Haptics.play(context, if (phase.work) HapticCue.INTERVAL_WORK else HapticCue.INTERVAL_REST)
                    cued = true
                }
                lastPhase = phase
            }
            stepsTracker?.let { tracker -> onStepsTick(tracker.advance(snapshot), snapshot, now) }
            shadowRun?.update(snapshot)?.let { onShadowTick(it, now) }
            val drift = zoneGuard?.check(now, snapshot.heartRateBpm.takeUnless { snapshot.paused }, snapshot.activeSeconds)
            when (drift) {
                ZoneGuard.Drift.TOO_HIGH -> nudge(HapticCue.ZONE_HIGH, now)
                ZoneGuard.Drift.TOO_LOW -> nudge(HapticCue.ZONE_LOW, now)
                null -> Unit
            }
            val pace = goalPaceGuard?.check(now, snapshot.speedMetresPerSecond.takeUnless { snapshot.paused })
            when (pace) {
                PaceGuard.Drift.TOO_FAST -> nudge(HapticCue.ZONE_HIGH, now)
                PaceGuard.Drift.TOO_SLOW -> nudge(HapticCue.ZONE_LOW, now)
                null -> Unit
            }
            warnLowBattery(mayBuzz = !cued && drift == null && pace == null)
            sweatLoss.onTick(now, snapshot.steps, snapshot.paused)
            if (now - wakeLockRenewedAt >= WAKE_LOCK_RENEW_MILLIS) {
                wakeLockRenewedAt = now
                wakeLock?.acquire(WAKE_LOCK_MILLIS)
            }
            if (now - lastCheckpointAt >= CHECKPOINT_MILLIS) {
                lastCheckpointAt = now
                store.saveCheckpoint(t.checkpoint(now).copy(goal = goalWatch?.header()))
            }
            handler?.postDelayed(this, 1_000)
        }
    }

    /** A line on the screen while the charge is at 15 percent or less, and one buzz for it; the workout goes on. */
    private fun warnLowBattery(mayBuzz: Boolean) {
        val battery = context.getSystemService(BatteryManager::class.java) ?: return
        val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        // Reads the charge, never `isCharging` alone: a property that is not there reads as Int.MIN_VALUE.
        val charging = battery.isCharging
        state.update { it.copy(lowBattery = percent in 0..LowBatteryWarning.THRESHOLD_PERCENT && !charging) }
        if (mayBuzz && lowBattery.check(if (percent in 0..100) percent else -1, charging)) {
            debug.event("Workout", "low_battery")
            Haptics.play(context, HapticCue.LOW_BATTERY)
        }
    }

    private fun publish(t: WorkoutTracker, now: Long = System.currentTimeMillis()): WorkoutSnapshot {
        val snapshot = t.snapshot(now)
        state.update { it.copy(snapshot = snapshot, gps = usesGps, gpsProblem = gpsProblem.takeIf { usesGps }) }
        return snapshot
    }

    override fun onSensorChanged(event: SensorEvent) {
        val t = tracker ?: return
        val at = SensorTime.epochMillisOf(event.timestamp)
        when (event.sensor.type) {
            Sensor.TYPE_STEP_COUNTER -> event.values.firstOrNull()?.let { t.onStepTotal(at, it.toLong()) }
            Sensor.TYPE_ACCELEROMETER -> {
                if (SensorTime.isStale(at) || event.values.size < AXES) return
                val (x, y, z) = event.values
                t.onAcceleration(at, sqrt(x * x + y * y + z * z).toDouble())
            }
            Sensor.TYPE_PRESSURE -> {
                val hpa = event.values.firstOrNull() ?: return
                if (SensorTime.isStale(at)) return
                ascent?.onPressure(at, hpa)?.let(t::onAscentMinute)
                t.onPressure(at, hpa)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onLocationChanged(location: Location) {
        val t = tracker ?: return
        val fix = WorkoutFix(
            epochMillis = location.time,
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeMetres = if (location.hasAltitude()) location.altitude else null,
            accuracyMetres = if (location.hasAccuracy()) location.accuracy.toDouble() else null,
            speedMetresPerSecond = if (location.hasSpeed()) location.speed.toDouble() else null,
        )
        phoneGps.onOwnFix(System.currentTimeMillis())
        takeFix(t, fix, System.currentTimeMillis())
    }

    /**
     * Positions of the phone for the workout that began at [startMillis], oldest first ([PhoneGpsSwitch] says whether
     * they are taken and whether the watch's GPS stays off). Ignored for any other workout, and without a route. Any thread.
     */
    fun phoneFixes(startMillis: Long, fixes: List<WearLinkWorkoutControl.PhoneFix>) {
        val heardAt = System.currentTimeMillis()
        post { t ->
            if (!usesGps || t.startMillis != startMillis) return@post
            for (fix in phoneGps.take(fixes, heardAt) { (t.snapshot(it).steps ?: 0).toLong() }) takeFix(t, fix, fix.epochMillis)
            switchGps(heardAt)
        }
    }

    private fun takeFix(t: WorkoutTracker, fix: WorkoutFix, now: Long) {
        t.onFix(fix)?.let(store::savePoint)
        if (t.accepted(fix)) shadowRun?.onFix(fix.latitude, fix.longitude, t.snapshot(now))
    }

    private fun switchGps(now: Long) {
        if (!usesGps) return
        if (phoneGps.update(now)) {
            debug.event("Workout", "own_gps", "on" to phoneGps.ownGpsOn)
            if (!phoneGps.ownGpsOn) {
                runCatching { locations.removeUpdates(this) }
                phoneGps.subscribed = false
                gpsProblem = null
            }
        }
        // Asked again until it is granted: a refused ask would leave the workout without a route.
        if (phoneGps.shouldSubscribe(now)) {
            handler?.let { h -> runCatching { requestLocation(h) }.onFailure { Log.w(TAG, "Location refused", it) } }
        }
    }

    private fun finish(atStop: RecoveryAtStop = RecoveryAtStop.NONE, endMillis: Long? = null) {
        val t = tracker ?: return
        val now = System.currentTimeMillis()
        val end = endMillis?.coerceIn(t.startMillis, now) ?: now
        // As of the stop: the screen chose it from a snapshot of a second ago.
        val rest = t.restRecovery(end).takeIf { atStop == RecoveryAtStop.FROM_REST }
        val workout = t.finish(end).copy(goal = goalWatch?.header())
        sweatLoss.expect(workout.startMillis)
        // Held from the phone before it is stored, as the sweat loss is: its lengths come with the analysis.
        val swimAnalysed = t.sport == WorkoutSport.SWIMMING_POOL && motionLog != null && settings().runningDynamics
        if (swimAnalysed) analysis.expect(workout.startMillis)
        val kept = store.finish(workout, now)
        if (kept) sweatLoss.finish(workout.startMillis) else sweatLoss.cancel()
        val last = t.snapshot(end)
        debug.event(
            "Workout", "stop",
            "sport" to t.sport.id, "durationMs" to workout.endMillis - workout.startMillis, "steps" to workout.steps, "saved" to kept,
        )
        val gps = usesGps
        val recovery = when {
            !kept -> null
            rest != null -> fromRest(rest)
            atStop == RecoveryAtStop.LIVE -> RecoveryState(end, end + RECOVERY_MILLIS)
            else -> null
        }
        if (recovery?.measuring == true) beginRecovery()
        val motion = motionLog?.also { it.stop() }?.file
        motionLog = null
        teardown(keepState = false)
        if (motion != null) {
            val prefs = settings()
            if (kept && prefs.runningDynamics && t.sport in SportAnalysisJob.SPORTS) {
                analysis.start(motion, workout, t.sport, prefs.poolLengthMetres, keepFile = keepsMotion(prefs))
            } else {
                analysis.release()
                if (!keepsMotion(prefs)) motion.delete()
            }
        } else if (swimAnalysed) {
            analysis.release()
        }
        state.update {
            WorkoutUiState(sport = t.sport, running = false, snapshot = last, finished = kept, gps = gps, startMillis = t.startMillis, recovery = recovery)
        }
        if (!kept) state.clearFinished()
        Haptics.play(context, hapticCueForWorkoutEnd(kept))
    }

    /** A recovery from the rest before the stop: its falls, from the moment the arm came to rest, are in the store already. */
    private fun fromRest(rest: RestRecovery): RecoveryState {
        val recovery = RecoveryState(rest.startMillis, rest.startMillis + RECOVERY_MILLIS)
        val falls = try {
            recoveryFalls(recovery)
        } catch (e: RuntimeException) {
            // A store that cannot be read gives no falls; the workout is saved all the same.
            Log.w(TAG, "Recovery not worked out", e)
            WorkoutMetrics.Recovery(null, null)
        }
        return recovery.copy(falls = falls)
    }

    /** The recovery's two minutes start: the heart rate stays live, and the processor awake until they end. */
    private fun beginRecovery() {
        isRecovering = true
        recoveryLock = context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, RECOVERY_WAKE_LOCK_TAG)
            .apply { setReferenceCounted(false) }
            .apply { acquire(RECOVERY_MILLIS + RECOVERY_SETTLE_MILLIS + WAKE_LOCK_SLACK_MILLIS) }
        mainHandler.postDelayed(recoveryEnd, RECOVERY_MILLIS + RECOVERY_SETTLE_MILLIS)
        debug.event("Workout", "recovery_start")
    }

    /**
     * The two minutes are over: the falls from the readings stored around them, on a thread of
     * their own since the store is read, and the heart rate back to its plan.
     */
    private fun finishRecovery() {
        val recovery = state.state.value.recovery?.takeIf { it.measuring } ?: return endRecovery()
        Thread({
            val falls = try {
                recoveryFalls(recovery)
            } catch (e: RuntimeException) {
                // A store that cannot be read gives no falls; the recovery ends all the same.
                Log.w(TAG, "Recovery not worked out", e)
                WorkoutMetrics.Recovery(null, null)
            }
            state.update { now ->
                if (now.recovery?.stopMillis != recovery.stopMillis) now else now.copy(recovery = now.recovery.copy(falls = falls))
            }
            mainHandler.post(::endRecovery)
        }, "WorkoutRecovery").start()
    }

    /** The falls of [recovery] from the heart rate stored around it, judged with the profile the phone sent. Reads the store. */
    private fun recoveryFalls(recovery: RecoveryState): WorkoutMetrics.Recovery {
        val beats = metricStore.since(
            WearMetrics.HEART_RATE, recovery.stopMillis - RECOVERY_LOOKBACK_MILLIS, RECOVERY_ROWS, recovery.untilMillis + RECOVERY_SETTLE_MILLIS,
        ).map { WorkoutMetrics.Beat(it.epochMillis, it.bpm) }
        val prefs = settings()
        val day = Instant.ofEpochMilli(recovery.stopMillis).atZone(ZoneId.systemDefault()).toLocalDate()
        val falls = WorkoutMetrics.recovery(beats, recovery.stopMillis, prefs.bodyProfile(), prefs.restingHeartRate, day)
        debug.event("Workout", "recovery_end", "readings" to beats.size, "measured" to (falls.oneMinuteBpm != null), "quality" to falls.quality.name)
        return falls
    }

    /** A recovery still measuring ends without its falls: a new workout began, or the service is going away. */
    private fun cancelRecovery() {
        if (!isRecovering) return
        mainHandler.removeCallbacks(recoveryEnd)
        state.update { it.copy(recovery = it.recovery?.let { recovery -> recovery.copy(falls = recovery.falls ?: WorkoutMetrics.Recovery(null, null)) }) }
        endRecovery()
    }

    private fun endRecovery() {
        if (!isRecovering) return
        isRecovering = false
        recoveryLock?.takeIf { it.isHeld }?.release()
        recoveryLock = null
        onActiveChange()
    }

    /** Whether the raw motion file stays: the development setting, in a build whose files adb reads. */
    private fun keepsMotion(prefs: WatchPreferences): Boolean = prefs.recordMotion && debug.isEnabled

    private fun teardown(keepState: Boolean) {
        // After a kept workout's finish the estimate is no longer the recorder's: it waits for its result alone.
        sweatLoss.cancel()
        sensors.unregisterListener(this)
        // A workout ended without its finish (dropped, or the service going away): its motion file goes too, unless kept.
        motionLog?.let { log ->
            log.stop()
            if (!keepsMotion(settings())) log.file?.delete()
        }
        motionLog = null
        runCatching { locations.removeUpdates(this) }
        handler?.removeCallbacksAndMessages(null)
        tracker = null
        shadowRun = null
        ascent = null
        isActive = false
        usesGps = false
        gpsSaver = false
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        thread?.quitSafely()
        thread = null
        handler = null
        if (keepState) state.update { WorkoutUiState() }
        mainHandler.post(onActiveChange)
    }

    private companion object {
        const val TAG = "WorkoutRecorder"
        const val GPS_CHECK_MILLIS = 3_000L
        const val CHECKPOINT_MILLIS = 10_000L

        /** The app's name, so the system's wake lock list says whose it is. */
        const val WAKE_LOCK_TAG = "OpenWatch:workout"

        /** How long one hold lasts if the tick stops renewing it. */
        const val WAKE_LOCK_MILLIS = 10L * 60 * 1000

        /** The tick renews the hold once a minute. */
        const val WAKE_LOCK_RENEW_MILLIS = 60_000L

        /** Two minutes after the stop: the fall after one is the one Cole et al. judged, the second shows its course. */
        const val RECOVERY_MILLIS = 2 * 60_000L

        /** Past the two minutes, so the last mark's readings (health-calculations takes one within 5 s) are stored. */
        const val RECOVERY_SETTLE_MILLIS = 10_000L

        /** Before the stop, where the recovery's peak is read. */
        const val RECOVERY_LOOKBACK_MILLIS = 60_000L

        /** Far above three minutes of readings at one a second. */
        const val RECOVERY_ROWS = 1_000

        const val RECOVERY_WAKE_LOCK_TAG = "OpenWatch:recovery"
        const val WAKE_LOCK_SLACK_MILLIS = 10_000L

        const val MINUTE_MILLIS = 60_000L

        /** A start further back than this is a workout taken from the stored minutes, not one begun now. */
        const val CREDIT_AFTER_MILLIS = MINUTE_MILLIS

        /** The furthest back a workout may begin: what `ActivityDetectionMonitor` looks back over. */
        const val MAX_CREDIT_MILLIS = 3 * 60 * MINUTE_MILLIS

        /** A row a minute over [MAX_CREDIT_MILLIS], and a heart rate a second. */
        const val CREDIT_STEP_ROWS = (MAX_CREDIT_MILLIS / MINUTE_MILLIS).toInt() + 2
        const val CREDIT_HEART_RATE_ROWS = (MAX_CREDIT_MILLIS / 1_000).toInt() + 1

        /** Five readings a second, the sleep minutes' own rate (`SleepMinuteRecorder`): the shared sensor runs no faster. */
        const val ACCELEROMETER_PERIOD_MICROS = 200_000
        const val AXES = 3
    }
}
