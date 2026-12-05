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
 * Android around it: the batched accelerometer, the charger and screen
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
 * sensor at each ([syncedHold], the default where that sensor is a wake-up
 * one), or with a lasting wake lock. Under the lock a timer asks every sensor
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
    /** Called on the handler thread when the sleep hold starts or stops. */
    private val onSleepHoldChange: (holding: Boolean) -> Unit = {},
    /** Empties the accelerometer's buffer at each heart rate wake-up; see [SensorWakeSync]. */
    private val wakeSync: SensorWakeSync? = null,
    /** Whether a sleep hold may rest on [wakeSync] instead of a lasting wake lock ([WearSettings.syncedSleepHold]). */
    private val syncedHold: () -> Boolean = { false },
    /** Called on the handler thread with the newest minute's start once minutes are stored; the steps wait for them. */
    private val onMinutesStored: (lastMinuteStartMillis: Long) -> Unit = {},
    /** Asks the heart rate sensor for its buffer, at each [holdTick]; the other sensors are [wakeSync]'s. Handler thread. */
    private val flushHeartRate: () -> Unit = {},
    /** The vendor's own bedtime switch, which [BedtimeMonitor] asks before Do Not Disturb; null on a watch without one. */
    private val bedtimeSignal: BedtimeSignal? = null,
    /**
     * The vendor's own collector of the wrist's movement (`VendorSources.motion`), read instead of the
     * accelerometer while the plan says so ([RecorderPlan.Plan.platformMotion]); null on a watch without one.
     */
    private val motion: MotionSource? = null,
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
            closeMinutes(System.currentTimeMillis())
        }
    }

    /** False on a watch without an accelerometer: then nothing will ever start. */
    val hasSensor: Boolean = batching.accelerometer != null

    override fun apply(plan: RecorderPlan.Plan) {
        if (!plan.sleepMinutes) return stop()
        if (!start()) return
        val wanted = plan.platformMotion
        handler?.post { useMotion(wanted) }
    }

    /** Whether the minutes read the vendor's collector now, not the accelerometer; for the debug snapshots. */
    @Volatile
    var motionFromPlatform: Boolean = false
        private set

    /** The collector failed this run: the accelerometer stands in until the plan stops asking for it. Handler thread; reset by [stop]. */
    @Volatile
    private var motionFailed = false
    /** When a batch last asked for the heart rate's, on the elapsed clock; the first batch always asks. Handler thread; reset by [stop]. */
    @Volatile
    private var heartRateFlushedAt = -HOLD_FLUSH_EVERY_MILLIS

    private val motionSink = object : MotionSource.Sink {
        override fun onAcceleration(epochMillis: Long, xG: Double, yG: Double, zG: Double) =
            aggregator.onAcceleration(epochMillis, xG, yG, zG)

        override fun onBatch() {
            val now = System.currentTimeMillis()
            // The collector's batch is the wake-up: the heart rate's batch is asked for in it, so a minute does not
            // close before its pulse arrives, and no lasting lock is needed for that.
            val elapsed = SystemClock.elapsedRealtime()
            if (elapsed - heartRateFlushedAt >= HOLD_FLUSH_EVERY_MILLIS) {
                heartRateFlushedAt = elapsed
                flushHeartRate()
            }
            closeMinutes(now)
        }

        override fun onFailed(why: String) {
            if (!motionFromPlatform) return
            debug.event("Motion", "failed", "why" to why)
            Log.w(TAG, "The vendor's movement failed, back to the accelerometer")
            motionFailed = true
            useMotion(wanted = true)
        }
    }

    /**
     * Reads the vendor's collector or the accelerometer, as [wanted] and the collector's last failure allow:
     * one of the two at a time, the accelerometer joined to [wakeSync] only while it is read. Handler thread.
     */
    private fun useMotion(wanted: Boolean) {
        if (!wanted) motionFailed = false
        val source = motion?.takeIf { wanted && !motionFailed }
        if ((source != null) == motionFromPlatform) return
        // Posted before a stop, run after it: that run is over, and the next one asks for itself.
        val workerHandler = handler?.takeIf { it.looper == Looper.myLooper() } ?: return
        if (source != null) {
            wakeSync?.leave(this)
            port.unregister(this)
            if (source.start(workerHandler, motionSink)) {
                motionFromPlatform = true
                debug.event("Motion", "platform")
                applyHold()
                return
            }
            motionFailed = true
        } else {
            motion?.stop()
            motionFromPlatform = false
        }
        if (registerAccelerometer(workerHandler)) wakeSync?.join(this) else Log.w(TAG, "Accelerometer listener not registered")
        debug.event("Motion", "sensor")
        applyHold()
    }

    /** The heart rate's latency, so both batches arrive in one wake-up. */
    private fun registerAccelerometer(workerHandler: Handler): Boolean {
        val accelerometer = batching.accelerometer ?: return false
        return port.register(
            "sleepMinutes",
            this,
            accelerometer,
            BatchingProfile.ACCELEROMETER_SAMPLING_MICROS,
            batching.reportLatencyMicros,
            workerHandler,
        )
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

    /** Starts recording. False when the watch has no accelerometer or the registration failed. */
    fun start(): Boolean {
        if (thread != null) return true
        val accelerometer = batching.accelerometer
        if (accelerometer == null) {
            Log.w(TAG, "No accelerometer")
            return false
        }
        // As a fresh recorder would: the last run's open minute and evidence are not this run's.
        aggregator = newAggregator()
        autoHold = SleepHold()
        worn = true
        ticking = false
        val worker = HandlerThread("SleepMinuteRecorder").apply { start() }
        val workerHandler = Handler(worker.looper)
        if (!registerAccelerometer(workerHandler)) {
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
        debug.log(TAG) { "Recording sleep minutes from ${accelerometer.name}" }
        return true
    }

    override fun stop() {
        val worker = thread ?: return
        wakeSync?.leave(this)
        port.unregister(this)
        runCatching { context.unregisterReceiver(receiver) }
        // Here, not on the old thread: a start right after this one subscribes again, and must find the motion stopped
        // and these as a fresh run has them.
        if (motionFromPlatform) motion?.stop()
        motionFromPlatform = false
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
            closeMinutes(System.currentTimeMillis())
        }
    }

    /** The heart rate sensor lost contact with the wrist. Any thread. */
    fun noteHeartRateContact(epochMillis: Long, contact: Boolean) {
        handler?.post { aggregator.onHeartRateContact(epochMillis, contact) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val at = SensorTime.epochMillisOf(event.timestamp)
        if (SensorTime.isStale(at)) return
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER || event.values.size < 3) return
        debug.arrival("accel")
        aggregator.onAcceleration(
            at,
            event.values[0] / GRAVITY,
            event.values[1] / GRAVITY,
            event.values[2] / GRAVITY,
        )
        closeMinutes(System.currentTimeMillis())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onFlushCompleted(sensor: Sensor?) {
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
        onSleepHoldChange(holding)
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
                ),
            )
        }
    }

    /** The wearer used the phone: an automatic hold ends at once. Any thread. */
    fun notePhoneActive(epochMillis: Long) {
        handler?.post {
            val wasHolding = autoHold.isHolding
            autoHold.onPhoneActive(epochMillis)
            debug.event("SleepHold", "phone_active", "endedHold" to wasHolding)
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
        if (closed.isEmpty()) return
        feedAutoHold(closed)
        applyHold()
        if (store.putAll(WearMetrics.SLEEP_MINUTES, closed)) onMinutesStored(closed.last().epochMillis)
        debug.log(TAG) { "Stored ${closed.size} minute(s) up to ${closed.last().epochMillis}" }
        if (now - lastPrunedAt > PRUNE_EVERY_MILLIS) {
            lastPrunedAt = now
            store.prune(WearMetrics.SLEEP_MINUTES, now)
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
        const val HOLD_TIMEOUT_MILLIS = 10L * 60 * 1000

        /** Readings arrive several times a second; the lock is renewed once a minute. */
        const val HOLD_RENEW_EVERY_MILLIS = 60L * 1000

        /**
         * How often a lasting hold asks the sensors for their buffers. Under the shortest
         * accelerometer buffer seen (48 seconds on a Galaxy Watch, 76 on a OnePlus Watch 2R) and
         * under the shared report latency, so a hub that keeps to neither loses nothing.
         */
        const val HOLD_FLUSH_EVERY_MILLIS = 30L * 1000

        /** Today's held minutes, saved for the next run of the process ([SleepHoldBudget.restore]). */
        const val HOLD_PREFS = "sleep_hold_budget"
        const val KEY_HOLD_DATE = "date"
        const val KEY_HOLD_LOCK_MIN = "lock_min"
        const val KEY_HOLD_SYNCED_MIN = "synced_min"
    }
}
