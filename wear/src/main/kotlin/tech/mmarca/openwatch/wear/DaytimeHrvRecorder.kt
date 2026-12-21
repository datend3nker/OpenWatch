package tech.mmarca.openwatch.wear

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import java.time.ZoneId
import tech.mmarca.openwatch.wear.sources.HrvWindowSource
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * Measures heart rate variability by day: every [DaytimeHrvSchedule.MIN_GAP_MILLIS] at most, in the
 * daytime hours, one one-minute window of the raw pulse signal, tried only when the wrist has
 * been still. Each window is kept as one [WearMetrics.HRV] row marked daytime (the `HD` line),
 * which the phone writes to Health Connect under a client id of its own. The watch only
 * collects: it computes no baseline and shows nothing of it.
 *
 * By day the sleep minute rows do not exist, so stillness is the accelerometer's own
 * ([Stillness], through [MotionTrace]): read for [DaytimeHrvSchedule.PROBE_MILLIS] before the light
 * is switched on, and through the window, whose result is dropped when the wrist moved.
 * A window waits while a workout, a sleep hold, the charger, a lit screen, a spot HRV or a blood
 * oxygen measurement has the watch ([claim], [spo2Busy]); the plan also stops the recorder
 * off the wrist and in a workout. The wake lock is held from the probe to the window's result only.
 * At most [DaytimeHrvSchedule.MAX_WINDOWS_PER_DAY] windows are started in a local day.
 *
 * The source is the one a spot HRV reads ([windows]: the wearer's choice, the heart-beat sensor,
 * or the raw pulse signal). Handler thread throughout.
 *
 * Source and heuristics: see [DaytimeHrvSchedule]. The RMSSD from a wrist PPG minute is an estimate, not an ECG value.
 */
internal class DaytimeHrvRecorder(
    private val context: Context,
    private val store: MetricStore,
    private val debug: DebugProtocol,
    private val windows: () -> HrvWindowSource?,
    private val heartRate: () -> SpotSensor<LiveHeartRate.Reading>?,
    private val motion: () -> SpotSensor<Motion>?,
    private val claim: SensorClaim,
    /** A night's sleep hold has the watch; the night's windows take it. */
    private val isHolding: () -> Boolean,
    /** A workout or its recovery is on. */
    private val workoutActive: () -> Boolean,
    /** A blood oxygen measurement shines its light now. */
    private val spo2Busy: () -> Boolean = { false },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : Recorder {

    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply { setReferenceCounted(false) }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val tick = Runnable { onTick() }

    // Handler thread only.
    private var nextAllowedAt = 0L
    private var day = 0L
    private var startedToday = 0
    private var attempt: Attempt? = null

    /** When the attempts of the last hour began; [DaytimeHrvSchedule.MAX_ATTEMPTS_PER_HOUR] bounds the wake lock. */
    private val attemptStarts = ArrayDeque<Long>()

    /** What one attempt holds while it runs; [close] lets all of it go. */
    private class Attempt(val startMillis: Long) {
        val trace = MotionTrace()
        var motionHandle: AutoCloseable? = null
        var pulseHandle: AutoCloseable? = null
        var source: HrvWindowSource? = null
        var windowStartedAt = 0L
        var offBody = false
        var finishing = false

        fun close() {
            motionHandle?.close()
            pulseHandle?.close()
            motionHandle = null
            pulseHandle = null
        }
    }

    override val isRunning: Boolean
        get() = thread != null

    override fun apply(plan: RecorderPlan.Plan) = setEnabled(plan.daytimeHrv)

    /** Starts or stops the recorder. Main thread. */
    fun setEnabled(enabled: Boolean) {
        if (enabled) start() else stop()
    }

    private fun start() {
        if (thread != null) return
        val worker = HandlerThread("DaytimeHrvRecorder").apply { start() }
        val workerHandler = Handler(worker.looper)
        thread = worker
        handler = workerHandler
        workerHandler.post {
            // A restart must not break the gap, nor reset the day's budget.
            val now = System.currentTimeMillis()
            val today = DaytimeHrvSchedule.startOfDay(now, zone())
            val kept = store.since(WearMetrics.HRV, today - 1, KEPT_LOOKBACK_ROWS).filter { it.daytime }
            day = today
            startedToday = kept.size
            kept.lastOrNull()?.let { nextAllowedAt = DaytimeHrvSchedule.nextStartAfter(it.epochMillis, DaytimeHrvSchedule.Outcome.STORED) }
            workerHandler.postDelayed(tick, TICK_MILLIS)
        }
        debug.event(TAG, "on")
    }

    override fun stop() {
        val worker = thread ?: return
        handler?.removeCallbacks(tick)
        handler?.post { abandon("stopped") }
        worker.quitSafely()
        thread = null
        handler = null
        debug.event(TAG, "off")
    }

    private fun onTick() {
        val workerHandler = handler ?: return
        val now = System.currentTimeMillis()
        val running = attempt
        if (running != null) {
            progress(running, now)
        } else if (mayAttempt(now)) {
            begin(now)
        }
        workerHandler.postDelayed(tick, if (attempt != null) ATTEMPT_TICK_MILLIS else TICK_MILLIS)
    }

    private fun mayAttempt(now: Long): Boolean {
        val zone = zone()
        val today = DaytimeHrvSchedule.startOfDay(now, zone)
        if (today != day) {
            day = today
            startedToday = 0
        }
        return DaytimeHrvSchedule.mayStart(now, nextAllowedAt, startedToday, zone, attemptStarts) && !disturbed()
    }

    /** Whether something else has the watch, or the wearer is on it. */
    private fun disturbed(): Boolean = isHolding() || workoutActive() || claim.holder != null || spo2Busy() || power.isInteractive || charging()

    private fun charging(): Boolean {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }

    /** Opens the accelerometer for the probe; the light waits until the wrist has been still for it. */
    private fun begin(now: Long) {
        val motionSensor = motion()
        if (motionSensor == null || windows()?.isAvailable != true) {
            // Nothing to measure with: try again much later, not every tick.
            nextAllowedAt = DaytimeHrvSchedule.nextStartAfter(now, DaytimeHrvSchedule.Outcome.SPOILED)
            return
        }
        val next = Attempt(now)
        next.motionHandle = motionSensor.listen(next.trace::add)
        if (next.motionHandle == null) {
            nextAllowedAt = DaytimeHrvSchedule.nextStartAfter(now, DaytimeHrvSchedule.Outcome.SPOILED)
            return
        }
        while (attemptStarts.isNotEmpty() && now - attemptStarts.first() >= ATTEMPT_HOUR_MILLIS) attemptStarts.removeFirst()
        attemptStarts.addLast(now)
        wakeLock.acquire(DaytimeHrvSchedule.PROBE_MILLIS + DaytimeHrvSchedule.WINDOW_MILLIS + WAKE_LOCK_SLACK_MILLIS)
        attempt = next
        debug.event(TAG, "probe_started")
    }

    private fun progress(running: Attempt, now: Long) {
        if (disturbed(running)) {
            abandon("disturbed")
            nextAllowedAt = DaytimeHrvSchedule.nextStartAfter(running.startMillis, DaytimeHrvSchedule.Outcome.NOT_STILL)
            return
        }
        when {
            running.finishing -> Unit
            running.windowStartedAt == 0L && now - running.startMillis >= DaytimeHrvSchedule.PROBE_MILLIS -> startWindow(running, now)
            running.windowStartedAt != 0L && now - running.windowStartedAt >= DaytimeHrvSchedule.WINDOW_MILLIS -> finishWindow(running, now)
        }
    }

    /** What ends an attempt early: the same things that keep one from starting, apart from this attempt's own claim. */
    private fun disturbed(running: Attempt): Boolean =
        isHolding() || workoutActive() || spo2Busy() || power.isInteractive || charging() ||
            (claim.holder != null && claim.holder != CLAIM)

    private fun startWindow(running: Attempt, now: Long) {
        if (running.trace.moved()) {
            debug.event(TAG, "dropped", "why" to "probe_moved")
            end(running, DaytimeHrvSchedule.Outcome.NOT_STILL)
            return
        }
        val source = windows()
        val workerHandler = handler
        if (source == null || workerHandler == null || !claim.take(CLAIM)) {
            end(running, DaytimeHrvSchedule.Outcome.REFUSED)
            return
        }
        // The pulse sensor keeps the light lit for the raw signal, and says when the watch is off the wrist.
        running.pulseHandle = heartRate()?.listen { reading ->
            running.offBody = reading == LiveHeartRate.Reading.NoContact
        }
        if (!source.begin(workerHandler, now, DaytimeHrvSchedule.MIN_CLEAN_BEATS)) {
            claim.release(CLAIM)
            end(running, DaytimeHrvSchedule.Outcome.REFUSED)
            return
        }
        running.source = source
        running.windowStartedAt = now
        startedToday++
        debug.event(TAG, "window_started", "today" to startedToday)
    }

    private fun finishWindow(running: Attempt, now: Long) {
        val source = running.source ?: return
        running.finishing = true
        val started = running.windowStartedAt
        source.finish(now) { result ->
            // The source answers on its own schedule; this attempt may have been abandoned meanwhile.
            handler?.post {
                if (attempt !== running) return@post
                claim.release(CLAIM)
                val hrv = result.hrv
                val keep = hrv != null && DaytimeHrvSchedule.keep(running.trace.moved(), running.offBody, hrv.beatCount, DaytimeHrvSchedule.MIN_CLEAN_BEATS)
                if (keep && hrv != null) {
                    val rmssd10 = Math.round(hrv.rmssdMillis * 10).toInt()
                    store.put(WearMetrics.HRV, WearLinkProtocol.HrvWindow(started, rmssd10, hrv.beatCount, daytime = true))
                    store.prune(WearMetrics.HRV, now)
                    debug.event(TAG, "window_stored", "startedAt" to started, "beats" to hrv.beatCount)
                } else {
                    debug.event(TAG, "dropped", "why" to if (running.trace.moved()) "movement" else "no_value", "startedAt" to started)
                }
                end(running, if (keep) DaytimeHrvSchedule.Outcome.STORED else DaytimeHrvSchedule.Outcome.SPOILED, started, hrv?.beatCount)
            }
        }
    }

    /** Lets go of everything the attempt held, and sets the next earliest start from when it began. */
    private fun end(running: Attempt, outcome: DaytimeHrvSchedule.Outcome, startedAt: Long = running.startMillis, beats: Int? = null) {
        // Counts only: what each attempt came to, so a day's yield can be read from the protocol.
        debug.event(
            TAG, "attempt_ended",
            "outcome" to outcome.name.lowercase(), "windowRan" to (running.windowStartedAt != 0L),
            "beats" to beats, "today" to startedToday, "lastHour" to attemptStarts.size,
        )
        running.close()
        if (wakeLock.isHeld) wakeLock.release()
        attempt = null
        nextAllowedAt = DaytimeHrvSchedule.nextStartAfter(startedAt, outcome)
    }

    /** Drops the attempt in progress without a result. */
    private fun abandon(why: String) {
        val running = attempt ?: return
        running.source?.cancel()
        if (claim.holder == CLAIM) claim.release(CLAIM)
        running.close()
        if (wakeLock.isHeld) wakeLock.release()
        attempt = null
        debug.event(TAG, "dropped", "why" to why)
    }

    private companion object {
        const val TAG = "DaytimeHrv"
        const val WAKE_LOCK_TAG = "OpenWatch:daytimeHrv"

        /** The daytime window's name on [SensorClaim]. */
        const val CLAIM = "daytime"

        const val TICK_MILLIS = 60_000L
        const val ATTEMPT_TICK_MILLIS = 5_000L

        /** Covers the source's wait for its last points after the window. */
        const val WAKE_LOCK_SLACK_MILLIS = 60_000L

        const val ATTEMPT_HOUR_MILLIS = 60 * 60_000L

        /** A day holds at most [DaytimeHrvSchedule.MAX_WINDOWS_PER_DAY] rows (40); this reads them all. */
        const val KEPT_LOOKBACK_ROWS = 200
    }
}
