package tech.mmarca.openwatch.wear

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorEventListener2
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import java.time.LocalDate
import java.util.TimeZone
import tech.mmarca.openwatch.wear.sources.BedtimeSignal
import tech.mmarca.openwatch.wear.sources.MotionSource
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * Records the sleep pipeline's input, one row per clock minute, into the
 * [MetricStore]. The math is [MinuteAggregator]'s; this class is the
 * Android around it: the batched movement sensor — the plain accelerometer,
 * or the linear-acceleration and gravity pair it sums back to that signal
 * where [BatchingProfile] chose the pair — the charger and screen
 * broadcasts, and what the other recorders hand over: the heart rate, and
 * whether the watch is worn ([WornMonitor]). Runs inside `WearAppService`, so it outlives the activity.
 *
 * The accelerometer needs no permission. It is registered batched at five
 * readings a second with the same report latency as the heart rate, so the
 * two share their wake-ups. On a watch whose hub lets a still arm sleep for
 * minutes, that is not enough: while bedtime mode is on, or [SleepHold] sees
 * sleep starting (a still wrist and a falling pulse, any time of day), the
 * watch is worn and off the charger, the hold keeps every minute whole
 * ([BedtimeHold]): with the heart rate sensor's wake-ups and a flush of every
 * sensor at each ([syncedHold], where that sensor is a wake-up one and no
 * synced hold has lost minutes, [SyncedHoldCheck]), or with a lasting wake lock. Under the lock a timer asks every sensor
 * for its buffer ([holdTick]): the lock keeps the processor awake, it does not
 * make a hub hand a batch over. [holdBudget] counts the minutes held per
 * day for the debug protocol. Everything runs on one handler thread; the
 * heart rate recorder posts to it.
 */
internal class SleepMinuteRecorder(
    private val context: Context,
    private val store: MetricStore,
    private val linkState: WearLinkState,
    private val debug: DebugProtocol,
    /** Registers the accelerometer; its variant and the latency are [batching]'s. */
    private val port: SensorPort,
    private val batching: BatchingProfile,
    /** Whether heart rate is being recorded: only then is a minute without one a sign of no wrist. */
    private val isHeartRateRecording: () -> Boolean,
    /** The steps counted in the minute that starts at the given time; read when the minute closes. */
    private val stepsInMinute: (minuteStartMillis: Long) -> Int = { 0 },
    /**
     * Called on the handler thread when the sleep hold starts or stops. A start that [SleepHold] made at
     * night, not bedtime mode, gives where its quiet run began ([SleepHold.nightQuietRunStart]): the
     * minutes the watch already judged asleep. Null for every other start, and for a stop.
     */
    private val onSleepHoldChange: (holding: Boolean, quietRunStart: Long?) -> Unit = { _, _ -> },
    /** Empties the accelerometer's buffer at each heart rate wake-up; see [SensorWakeSync]. */
    private val wakeSync: SensorWakeSync? = null,
    /** Whether a sleep hold may rest on [wakeSync] instead of a lasting wake lock ([WearSettings.syncedSleepHold]). */
    private val syncedHold: () -> Boolean = { false },
    /** A synced hold ended with minutes lost. */
    private val onSyncedHoldFailed: () -> Unit = {},
    /** Called on the handler thread with the newest minute's start once minutes are stored; the steps wait for them. */
    private val onMinutesStored: (lastMinuteStartMillis: Long) -> Unit = {},
    /** Asks the heart rate sensor for its buffer, at each [holdTick]; the other sensors are [wakeSync]'s. Handler thread. */
    private val flushHeartRate: () -> Unit = {},
    /** The vendor's own bedtime switch, which [BedtimeMonitor] asks before Do Not Disturb; null on a watch without one. */
    private val bedtimeSignal: BedtimeSignal? = null,
    /**
     * The vendor's own collector of the wrist's movement (`VendorSources.motion`), read instead of the
     * movement sensors while the plan says so ([RecorderPlan.Plan.platformMotion]); null on a watch without one.
     */
    private val motion: MotionSource? = null,
    /** The wall clock, and the time on it of a sensor event stamped in elapsed-realtime nanoseconds; their own but in a test. */
    private val now: () -> Long = System::currentTimeMillis,
    private val eventTime: (elapsedRealtimeNanos: Long) -> Long = SensorTime::epochMillisOf,
) : Recorder, SensorEventListener2 {

    /** New at each [start]: a run of the recorder begins with no open minute and no evidence of sleep. */
    private var aggregator = newAggregator()

    /** Volatile: [isRunning] is read by the step recorder's thread too. */
    @Volatile
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var lastPrunedAt = 0L

    // Read and written on the handler thread only.
    private var worn = true
    private var charging = false
    private var bedtime: BedtimeMonitor? = null
    private var hold = BedtimeHold.OFF
    private var holdRenewedAt = 0L
    private var autoHold = SleepHold()

    /** Whether [holdTick] is posted: one timer, however often [applyHold] runs. */
    private var ticking = false

    // The linear-acceleration and gravity pair's pairing, handler thread only. A hub hands a buffer
    // over a sensor at a time, so either stream may run minutes ahead of the other: both wait here,
    // oldest first, and a linear acceleration is paired once the gravity stream has passed it.
    private val pairs = batching.motion.size > 1
    private val linearPending = ArrayDeque<MotionReading>()
    private val gravityPending = ArrayDeque<MotionReading>()

    /** The newest gravity reading at or before the oldest linear acceleration still waiting. */
    private var gravityBefore: MotionReading? = null

    /** The pair's sensors whose flush has completed in the cycle that runs; both, and nothing more is on its way. */
    private val flushedTypes = HashSet<Int>()

    /** A buffer holds no more readings than this, so neither queue grows past it. */
    private val pendingLimit = (batching.motion.maxOfOrNull { it.fifoMax } ?: 0).coerceIn(MIN_PENDING_READINGS, MAX_PENDING_READINGS)

    /** When this run registered its sensors: a reading of the pair stamped before it is not this run's. */
    private var startedAt = 0L

    /**
     * While the lasting lock is held, every [HOLD_FLUSH_EVERY_MILLIS]: every sensor's buffer is
     * asked for, and the minutes old enough are closed.
     *
     * The lock keeps the processor awake; it does not make the hub deliver. A hub may hold a
     * sensor that cannot wake the watch past its report latency, until its buffer is full: for a
     * heart rate sensor with a buffer of hours that is the whole night, for an accelerometer
     * with one of a minute it is readings lost while the arm is still. Reported on a watch whose
     * heart rate sensor has no waking variant: four of seven minutes stored during a hold. So
     * the hold does not wait for a batch. The timer is a `Handler` delay, which counts only
     * while the processor is awake: under the lock that is all the time. It also closes the
     * minutes and renews the lock when no reading arrives to do either.
     */
    private val holdTick = Runnable {
        ticking = false
        // Renews the lock, or takes it again after a stall outlasted it, and posts the next tick.
        applyHold()
        if (wakeLock.isHeld) {
            flushHeld()
            closeMinutes(now())
        }
    }

    /** False on a watch with no movement sensor: then nothing will ever start. */
    val hasSensor: Boolean = batching.motion.isNotEmpty()

    override fun apply(plan: RecorderPlan.Plan) {
        if (!plan.sleepMinutes) return stop()
        if (!start()) return
        val wanted = plan.platformMotion
        motionWanted = wanted
        handler?.post { useMotion(wanted) }
    }

    /** What the plan last asked of the vendor's collector; for [resetMotionFallBack]. */
    @Volatile
    private var motionWanted = false

    /**
     * Guards the switch to the vendor's collector against a [stop] on another thread: [motionRun] moves with
     * every stop, so a collector that started for a run already over is stopped again, not kept.
     */
    private val motionLock = Any()
    private var motionRun = 0

    /**
     * Tries the vendor's collector again after it failed: the watch is worn again, as the heart rate's own
     * fall-back is ([HeartRateRecorder.resetFallBack]); its failure was likely the wrist's absence.
     */
    fun resetMotionFallBack() {
        handler?.post {
            if (!motionFailed) return@post
            motionFailed = false
            useMotion(motionWanted)
        }
    }

    /** Whether the minutes read the vendor's collector now, not the movement sensors; for the debug snapshots. */
    @Volatile
    var motionFromPlatform: Boolean = false
        private set

    /** The collector failed this run: the sensors stand in until the plan stops asking for it. Handler thread; reset by [stop]. */
    @Volatile
    private var motionFailed = false

    /** When a batch last asked for the heart rate's, on the elapsed clock; the first batch always asks. Handler thread; reset by [stop]. */
    @Volatile
    private var heartRateFlushedAt = -HOLD_FLUSH_EVERY_MILLIS

    /** The vendor collector's minutes of movement, for the activity detection. Handler thread. */
    private val movement = MovementMinutes()

    private val motionSink = object : MotionSource.Sink {
        override fun onAcceleration(epochMillis: Long, xG: Double, yG: Double, zG: Double) =
            aggregator.onAcceleration(epochMillis, xG, yG, zG)

        override fun onRawAcceleration(epochMillis: Long, xG: Double, yG: Double, zG: Double) {
            // Readings the collector already hands over: telling the minute costs no wake-up of its own.
            val closed = movement.add(epochMillis, xG, yG, zG) ?: return
            store.put(WearMetrics.MOVEMENT, closed)
        }

        override fun onBatch() {
            // The collector's batch is the wake-up: the heart rate's batch is asked for in it, so a minute does not
            // close before its pulse arrives, and no lasting lock is needed for that.
            val elapsed = SystemClock.elapsedRealtime()
            if (elapsed - heartRateFlushedAt >= HOLD_FLUSH_EVERY_MILLIS) {
                heartRateFlushedAt = elapsed
                flushHeartRate()
            }
            closeMinutes(now())
        }

        override fun onFailed(why: String) {
            if (!motionFromPlatform) return
            debug.event("Motion", "failed", "why" to why)
            Log.w(TAG, "The vendor's movement failed, back to the movement sensors")
            motionFailed = true
            useMotion(wanted = true)
        }
    }

    /**
     * Reads the vendor's collector or the movement sensors, as [wanted] and the collector's last failure allow:
     * one of the two at a time, the sensors joined to [wakeSync] only while they are read. Handler thread.
     */
    private fun useMotion(wanted: Boolean) {
        if (!wanted) motionFailed = false
        val source = motion?.takeIf { wanted && !motionFailed }
        if ((source != null) == motionFromPlatform) return
        // Posted before a stop, run after it: that run is over, and the next one asks for itself.
        val workerHandler = handler?.takeIf { it.looper == Looper.myLooper() } ?: return
        // A minute of movement is the collector's alone: one it began before a switch is not finished.
        movement.reset()
        val run = synchronized(motionLock) { motionRun }
        if (source != null) {
            wakeSync?.leave(this)
            port.unregister(this)
            clearPairs()
            if (source.start(workerHandler, motionSink)) {
                val current = synchronized(motionLock) {
                    // A stop came while it started: that run's collector goes too.
                    (run == motionRun).also { if (it) motionFromPlatform = true else source.stop() }
                }
                if (!current) return
                debug.event("Motion", "platform")
                applyHold()
                return
            }
            motionFailed = true
        } else {
            motion?.stop()
            motionFromPlatform = false
        }
        // A pair's buffered readings from before are not read again: the collector had those minutes.
        startedAt = now()
        if (registerMotion(workerHandler)) wakeSync?.join(this) else Log.w(TAG, "Accelerometer listener not registered")
        debug.event("Motion", "sensor")
        applyHold()
    }

    /** Every movement sensor of [batching], at the heart rate's latency so both batches arrive in one wake-up; all or none. */
    private fun registerMotion(workerHandler: Handler): Boolean {
        val registered = batching.motion.map { sensor ->
            port.register(tagOf(sensor), this, sensor, BatchingProfile.ACCELEROMETER_SAMPLING_MICROS, batching.reportLatencyMicros, workerHandler)
        }
        if (registered.all { it }) return true
        port.unregister(this)
        return false
    }

    /** The pair's queues and flush cycle, as a fresh run has them. Handler thread, or before the run's thread starts. */
    private fun clearPairs() {
        linearPending.clear()
        gravityPending.clear()
        gravityBefore = null
        flushedTypes.clear()
    }

    /** A movement sensor's name in the debug protocol: the pair's two apart, so the report shows both. */
    private fun tagOf(sensor: SensorFacts) = when (sensor.type) {
        WatchHardware.LINEAR_ACCELERATION -> "sleepMinutesLinear"
        WatchHardware.GRAVITY -> "sleepMinutesGravity"
        else -> "sleepMinutes"
    }

    private fun newAggregator() = MinuteAggregator(
        offsetSecondsAt = { TimeZone.getDefault().getOffset(it) / 1000 },
        isHeartRateRecording = isHeartRateRecording,
    )

    /**
     * True while the wake lock is held for sleep, whatever started it:
     * bedtime mode or [SleepHold]. The one state others read (also in
     * `WearLinkState.sleepHoldActive`); heart rate runs at full rate while it is true.
     */
    @Volatile
    var isSleepHolding: Boolean = false
        private set

    /** Whether the hold keeps a lasting wake lock now (false for a synced hold, or no hold). */
    val holdsLastingLock: Boolean
        get() = wakeLock.isHeld

    /** The minutes held today and on the days before, by how; kept across runs, read by the debug snapshots. */
    val holdBudget = SleepHoldBudget()

    /** When the running synced hold began; null outside one. */
    private var syncedSince: Long? = null

    /** What [holdBudget] last saved for the next run; on the handler thread. */
    private var savedHold: SleepHoldBudget.Day? = null
    private val wakeLock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
        .apply { setReferenceCounted(false) }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val now = System.currentTimeMillis()
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> aggregator.onScreenOn(now)
                Intent.ACTION_POWER_CONNECTED -> setCharging(now, true)
                Intent.ACTION_POWER_DISCONNECTED -> setCharging(now, false)
            }
        }
    }

    override val isRunning: Boolean
        get() = thread != null

    /** Starts recording. False when the watch has no movement sensor or a registration failed. */
    fun start(): Boolean {
        if (thread != null) return true
        if (batching.motion.isEmpty()) {
            Log.w(TAG, "No accelerometer")
            return false
        }
        // As a fresh recorder would: the last run's open minute, evidence and pair state are not this run's.
        aggregator = newAggregator()
        autoHold = SleepHold()
        worn = true
        ticking = false
        clearPairs()
        startedAt = now()
        val worker = HandlerThread("SleepMinuteRecorder").apply { start() }
        val workerHandler = Handler(worker.looper)
        // The level [SleepHold] needs is of readings seen while awake, so a restart right before the
        // quiet of the night does not wait for fresh ones: the heart rate the watch already kept serves
        // as a start. A night's own sleeping pulse would pull the level down, but that reach, a few
        // hours, holds mostly the evening the wearer was awake; worse at most, the hold starts a little
        // later on a run right into sleep, never wrongly on a day's own quiet sit, whose level is its own.
        // Posted before the listener is registered, so it runs before the first minute is fed, and
        // off the main thread, where [start] is called: up to [SEED_LEVEL_LIMIT] rows to read and decode.
        val hold = autoHold
        workerHandler.post {
            hold.seedLevel(store.newest(WearMetrics.HEART_RATE, System.currentTimeMillis() - SEED_LOOKBACK_MILLIS, SEED_LEVEL_LIMIT))
        }
        if (!registerMotion(workerHandler)) {
            worker.quitSafely()
            Log.w(TAG, "Accelerometer listener not registered")
            return false
        }
        // The sticky battery broadcast seeds the charging state; the two power actions follow it.
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        // Restored before anything is counted: the first count would start today at zero and save that.
        workerHandler.post { restoreHold(System.currentTimeMillis()) }
        workerHandler.post { setCharging(System.currentTimeMillis(), plugged != 0) }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        context.registerReceiver(receiver, filter, null, workerHandler)
        thread = worker
        handler = workerHandler
        wakeSync?.join(this)
        workerHandler.post {
            bedtime = BedtimeMonitor(context, workerHandler, bedtimeSignal) { applyHold() }.also { it.start() }
            applyHold()
        }
        debug.log(TAG) { "Recording sleep minutes from ${batching.motion.joinToString { it.name }}" }
        return true
    }

    override fun stop() {
        val worker = thread ?: return
        wakeSync?.leave(this)
        port.unregister(this)
        runCatching { context.unregisterReceiver(receiver) }
        // Here, not on the old thread: a start right after this one subscribes again, and must find the motion stopped
        // and these as a fresh run has them.
        synchronized(motionLock) {
            motionRun++
            if (motionFromPlatform) motion?.stop()
            motionFromPlatform = false
        }
        motionFailed = false
        heartRateFlushedAt = -HOLD_FLUSH_EVERY_MILLIS
        handler?.post {
            bedtime?.stop()
            bedtime = null
            setTicking(false)
            if (wakeLock.isHeld) wakeLock.release()
            hold = BedtimeHold.OFF
            autoHold.onNotWorn()
            setSleepHolding(false)
            countHold(System.currentTimeMillis(), SleepHoldBudget.Mode.NONE)
            // Unjudged: the minutes a stopped recorder missed say nothing about the wake-ups.
            syncedSince = null
            linkState.update { it.copy(bedtimeHold = BedtimeHold.OFF) }
        }
        worker.quitSafely()
        thread = null
        handler = null
        Log.i(TAG, "Stopped recording sleep minutes")
    }

    /** A heart rate sample the other recorder stored. Any thread. */
    fun noteHeartRate(epochMillis: Long, bpm: Int) {
        handler?.post { aggregator.onHeartRate(epochMillis, bpm) }
    }

    /** The off-body sensor's reading. Any thread. Without that sensor, the heart rate tells. */
    fun noteWorn(epochMillis: Long, worn: Boolean) {
        if (SensorTime.isStale(epochMillis)) return
        handler?.post {
            this.worn = worn
            if (!worn) autoHold.onNotWorn()
            aggregator.onWorn(epochMillis, worn)
            applyHold()
            closeMinutes(now())
        }
    }

    /** The heart rate sensor lost contact with the wrist. Any thread. */
    fun noteHeartRateContact(epochMillis: Long, contact: Boolean) {
        handler?.post { aggregator.onHeartRateContact(epochMillis, contact) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val at = eventTime(event.timestamp)
        if (event.values.size < 3) return
        val reading = MotionReading(at, event.values[0] / GRAVITY, event.values[1] / GRAVITY, event.values[2] / GRAVITY)
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                if (SensorTime.isStale(at, now())) return
                debug.arrival("accel")
                aggregator.onAcceleration(at, reading.xG, reading.yG, reading.zG)
                closeMinutes(now())
            }
            // The pair's buffers hold hours, so a reading minutes old is no stale one; one from before this run is.
            Sensor.TYPE_LINEAR_ACCELERATION -> if (at >= startedAt) {
                linearPending.addLast(reading)
                pairMotion(all = false)
            }
            Sensor.TYPE_GRAVITY -> if (at >= startedAt) {
                gravityPending.addLast(reading)
                pairMotion(all = false)
            }
        }
    }

    /**
     * Sums each waiting linear acceleration with the gravity reading nearest in time, oldest first:
     * the two make the plain accelerometer's signal, whose features the minutes read. A linear
     * acceleration waits until the gravity stream has a reading of its instant or after it, since a hub
     * hands the two buffers over one after the other and the nearer gravity may still be on its way; with [all],
     * once both flushes are done, or with more waiting than a buffer holds, the newest gravity before
     * it stands in. It moves with the wrist's turns, not between them. One with no gravity at all is
     * dropped.
     *
     * The minutes close by the readings' own time, not the clock's: a buffer handed over minutes
     * late still fills each of its minutes before the next one closes it.
     */
    private fun pairMotion(all: Boolean) {
        while (true) {
            val linear = linearPending.firstOrNull() ?: break
            while (true) {
                val next = gravityPending.firstOrNull() ?: break
                if (next.at > linear.at) break
                gravityBefore = gravityPending.removeFirst()
            }
            val before = gravityBefore
            val after = gravityPending.firstOrNull()
            // A gravity reading of the same instant is the nearest there can be; the fusion sensors often share a stamp.
            val settled = after != null || before?.at == linear.at
            if (!settled && !all && linearPending.size <= pendingLimit) break
            linearPending.removeFirst()
            val gravity = when {
                before == null -> after
                after == null -> before
                after.at - linear.at < linear.at - before.at -> after
                else -> before
            } ?: continue
            debug.arrival("accel")
            aggregator.onAcceleration(linear.at, linear.xG + gravity.xG, linear.yG + gravity.yG, linear.zG + gravity.zG)
            closeMinutes(linear.at)
        }
        // With no linear acceleration waiting, gravity only queues for the ones to come.
        while (gravityPending.size > pendingLimit) gravityBefore = gravityPending.removeFirst()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onFlushCompleted(sensor: Sensor?) {
        if (pairs && sensor != null) {
            // The pair's flush is done once both sensors' are: only then has every reading arrived.
            flushedTypes += sensor.type
            if (flushedTypes.size < batching.motion.size) return
        }
        if (pairs) {
            flushedTypes.clear()
            pairMotion(all = true)
        }
        wakeSync?.flushed(this)
    }

    private fun setCharging(now: Long, plugged: Boolean) {
        charging = plugged
        if (plugged) autoHold.onNotWorn()
        aggregator.onCharging(now, plugged)
        applyHold()
    }

    /**
     * Takes or drops the wake lock for the current state: held while
     * bedtime mode is on or [SleepHold] sees sleep starting, the watch is
     * worn and off the charger. Taken with a short timeout and renewed at
     * most once a minute while holding, so a stuck thread or a missed
     * broadcast costs at most [HOLD_TIMEOUT_MILLIS].
     */
    private fun applyHold() {
        val next = BedtimeHold.decide(bedtime?.isBedtime == true, worn, charging)
        val holding = next == BedtimeHold.HOLDING || (autoHold.isHolding && worn && !charging)
        // A synced hold keeps the minutes whole with the heart rate's wake-ups and no lasting lock; the vendor's
        // collector keeps them whole by itself, the processor waking for its batches.
        val lasting = holding && !syncedHold() && !motionFromPlatform
        if (lasting) {
            val now = SystemClock.elapsedRealtime()
            if (!wakeLock.isHeld || now - holdRenewedAt >= HOLD_RENEW_EVERY_MILLIS) {
                wakeLock.acquire(HOLD_TIMEOUT_MILLIS)
                holdRenewedAt = now
            }
        } else if (wakeLock.isHeld) {
            wakeLock.release()
        }
        setTicking(lasting)
        if (next != hold) {
            hold = next
            Log.i(TAG, "Bedtime hold: $next")
            linkState.update { it.copy(bedtimeHold = next) }
        }
        setSleepHolding(holding)
        val mode = when {
            !holding -> SleepHoldBudget.Mode.NONE
            lasting -> SleepHoldBudget.Mode.LOCK
            else -> SleepHoldBudget.Mode.SYNCED
        }
        countHold(System.currentTimeMillis(), mode)
        checkSynced(System.currentTimeMillis(), mode)
    }

    /**
     * Judges the hold that just ended, if it was synced throughout: one that changed to the lock on the way,
     * or read the vendor's movement, says nothing about the wake-ups.
     */
    private fun checkSynced(now: Long, mode: SleepHoldBudget.Mode) {
        val from = syncedSince
        if (mode == SleepHoldBudget.Mode.SYNCED && !motionFromPlatform) {
            if (from == null) syncedSince = now
            return
        }
        syncedSince = null
        if (from == null || mode != SleepHoldBudget.Mode.NONE) return
        val rows = store.since(WearMetrics.SLEEP_MINUTES, from, MAX_JUDGED_MINUTES, now)
        if (SyncedHoldCheck.whole(from, now, rows) == false) {
            debug.event("SleepHold", "synced_failed", "rows" to rows.size, "minutes" to (now - from) / 60_000)
            onSyncedHoldFailed()
        }
    }

    /** Starts or stops [holdTick] with the lasting lock. Handler thread. */
    private fun setTicking(on: Boolean) {
        if (on == ticking) return
        ticking = on
        if (on) handler?.postDelayed(holdTick, HOLD_FLUSH_EVERY_MILLIS) else handler?.removeCallbacks(holdTick)
    }

    /** Every sensor's buffer, now: the heart rate's, and through [wakeSync] every batched recorder's, this one's too. */
    private fun flushHeld() {
        debug.count("hold.flushes")
        flushHeartRate()
        if (wakeSync != null) wakeSync.onWake() else port.flush(this)
    }

    /** The minutes held per day, for the debug protocol: a line per finished day, one when today's lock passes the budget. */
    private fun countHold(now: Long, mode: SleepHoldBudget.Mode) {
        for (day in holdBudget.update(now, mode)) dayLine(day)
        holdBudget.newlyOverBudget(now)?.let { day ->
            debug.event("SleepHold", "over_budget", "lockMin" to day.lockMinutes, "budgetMin" to SleepHoldBudget.LOCK_BUDGET_MINUTES)
        }
        val today = holdBudget.today(now)
        if (today != savedHold) {
            savedHold = today
            holdPrefs().edit {
                putString(KEY_HOLD_DATE, today.date.toString())
                putLong(KEY_HOLD_LOCK_MIN, today.lockMinutes)
                putLong(KEY_HOLD_SYNCED_MIN, today.syncedMinutes)
            }
        }
    }

    /** The minutes a previous run of the process held today: an update or a restart does not start the day at zero. */
    private fun restoreHold(now: Long) {
        val prefs = holdPrefs()
        val date = prefs.getString(KEY_HOLD_DATE, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return
        val saved = SleepHoldBudget.Day(date, prefs.getLong(KEY_HOLD_LOCK_MIN, 0), prefs.getLong(KEY_HOLD_SYNCED_MIN, 0))
        for (day in holdBudget.restore(saved, now)) dayLine(day)
    }

    private fun holdPrefs() = context.getSharedPreferences(HOLD_PREFS, Context.MODE_PRIVATE)

    private fun dayLine(day: SleepHoldBudget.Day) {
        debug.event(
            "SleepHold", "day",
            "date" to day.date.toString(), "lockMin" to day.lockMinutes, "syncedMin" to day.syncedMinutes,
            "budgetMin" to SleepHoldBudget.LOCK_BUDGET_MINUTES,
        )
    }

    private fun setSleepHolding(holding: Boolean) {
        if (holding == isSleepHolding) return
        isSleepHolding = holding
        Log.i(TAG, "Sleep hold: $holding")
        debug.event("SleepHold", if (holding) "on" else "off", "bedtime" to (hold == BedtimeHold.HOLDING))
        linkState.update { it.copy(sleepHoldActive = holding) }
        // Bedtime mode starts a hold before sleep, not after a quiet run: it reaches back to nothing.
        onSleepHoldChange(holding, autoHold.nightQuietRunStart.takeIf { holding && hold != BedtimeHold.HOLDING })
    }

    private fun feedAutoHold(closed: List<WearLinkProtocol.SleepMinute>) {
        for (row in closed) {
            val notWorn = row.hasFlag(WearLinkProtocol.FLAG_OFF_BODY) || row.hasFlag(WearLinkProtocol.FLAG_CHARGING)
            autoHold.onMinute(
                SleepHold.Minute(
                    epochMillis = row.epochMillis,
                    movement = row.movement,
                    bpm = row.bpm,
                    screenOn = row.hasFlag(WearLinkProtocol.FLAG_SCREEN_ON),
                    steps = stepsInMinute(row.epochMillis),
                    worn = !notWorn,
                    daytime = isDaytime(row.epochMillis),
                    // A sparse minute's few spans say little about the angle.
                    angleChange = row.zAngleDelta.takeUnless { row.hasFlag(WearLinkProtocol.FLAG_SPARSE) },
                ),
            )
        }
    }

    /** The wearer used the phone: one waking minute for the automatic hold, nothing more. Any thread. */
    fun notePhoneActive(epochMillis: Long) {
        handler?.post {
            autoHold.onPhoneActive(epochMillis)
            debug.event("SleepHold", "phone_active", "duringHold" to autoHold.isHolding)
            applyHold()
        }
    }

    private fun isDaytime(epochMillis: Long): Boolean {
        val hour = java.time.Instant.ofEpochMilli(epochMillis).atZone(java.time.ZoneId.systemDefault()).hour
        return hour in DAY_START_HOUR until DAY_END_HOUR
    }

    private fun closeMinutes(now: Long) {
        if (wakeLock.isHeld) applyHold()
        val closed = aggregator.close(now)
        // A late heart rate fills in a stored minute, or makes one; the hold takes it too.
        val revised = aggregator.revisions()
        if (closed.isEmpty() && revised.isEmpty()) return
        val stored = (revised + closed).sortedBy { it.epochMillis }
        feedAutoHold(stored)
        applyHold()
        if (store.putAll(WearMetrics.SLEEP_MINUTES, stored)) onMinutesStored(stored.last().epochMillis)
        debug.log(TAG) { "Stored ${closed.size} minute(s), ${revised.size} filled in late" }
        if (now - lastPrunedAt > PRUNE_EVERY_MILLIS) {
            lastPrunedAt = now
            store.prune(WearMetrics.SLEEP_MINUTES, now)
            store.prune(WearMetrics.MOVEMENT, now)
        }
    }

    private companion object {
        const val TAG = "SleepMinuteRecorder"

        /** The day [SleepHold] asks a longer quiet run of. */
        const val DAY_START_HOUR = 6
        const val DAY_END_HOUR = 22

        /** Standard gravity: the sensor reports m/s², the specification works in g. */
        const val GRAVITY = 9.80665

        const val PRUNE_EVERY_MILLIS = 6L * 60 * 60 * 1000

        const val WAKE_LOCK_TAG = "OpenWatch:bedtime"

        /** Several batches long, so one late batch does not drop the lock. */
        /** More rows than a day holds, the cap of a judged hold. */
        const val MAX_JUDGED_MINUTES = 2_000
        const val HOLD_TIMEOUT_MILLIS = 10L * 60 * 1000

        /** Readings arrive several times a second; the lock is renewed once a minute. */
        const val HOLD_RENEW_EVERY_MILLIS = 60L * 1000

        /**
         * How often a lasting hold asks the sensors for their buffers. Under the shortest
         * accelerometer buffer seen (48 seconds on a Galaxy Watch, 76 on a OnePlus Watch 2R) and
         * under the shared report latency, so a hub that keeps to neither loses nothing.
         */
        const val HOLD_FLUSH_EVERY_MILLIS = 30L * 1000

        /** How far back [SleepHold.seedLevel] reads: a day covers the evening even in power save (a reading every ten minutes). */
        const val SEED_LOOKBACK_MILLIS = 24L * 60 * 60 * 1000

        /**
         * The newest readings [SleepHold.seedLevel] reads: [SleepHold.Config.levelReadings] minutes
         * (180) at the full ten-second rate, six a minute. At a slower rate they reach further back.
         */
        const val SEED_LEVEL_LIMIT = 180 * 6

        /** Today's held minutes, saved for the next run of the process ([SleepHoldBudget.restore]). */
        const val HOLD_PREFS = "sleep_hold_budget"
        const val KEY_HOLD_DATE = "date"
        const val KEY_HOLD_LOCK_MIN = "lock_min"
        const val KEY_HOLD_SYNCED_MIN = "synced_min"

        /** The pair's readings waiting to be paired, at most: a buffer's worth, within these bounds. */
        const val MIN_PENDING_READINGS = 512
        const val MAX_PENDING_READINGS = 65_536
    }
}

/** One reading of a movement sensor, in g, at its own time. */
private class MotionReading(val at: Long, val xG: Double, val yG: Double, val zG: Double)
