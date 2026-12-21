package tech.mmarca.openwatch.wear

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import tech.mmarca.healthcalculations.signal.NightHrv
import tech.mmarca.openwatch.wear.sources.HrvWindowSource
import tech.mmarca.openwatch.wear.sources.NightWindowResult
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * Measures heart rate variability at night: a five-minute window while the
 * arm lies still, at most every 15 minutes and [NightHrvSchedule.MAX_WINDOWS_PER_NIGHT] a night, one [WearMetrics.HRV] row per
 * good window.
 *
 * The rule for when to measure is `NightHrvSchedule` (pure); the beats come
 * from an [HrvWindowSource], one of those the watch's vendor offers
 * ([NightHrvSources]): its default, or the one the wearer chose
 * ([WearSettings.hrvSource]) where the watch has it and it may be used.
 * This class is the clock, the wake lock and the store around them. A window
 * starts only while the sleep recorder holds the processor awake
 * ([BedtimeHold.HOLDING]: bedtime mode or detected sleep, worn, off the charger) and the last
 * ten minute rows show no movement. The result waits until the minute rows
 * that cover the window have closed, and is dropped when the arm moved. A
 * spot HRV the wearer started holds the sensor ([SensorClaim]) for its three
 * minutes; a window does not start meanwhile and is tried at the next tick.
 *
 * Everything runs on one handler thread, which also does the SQLite work.
 */
/**
 * One source a night window can read: the [id] the wearer chooses it by, its [name] in the debug
 * protocol, and whether it may be used now ([isPermitted]: a source behind a grant of its own).
 */
internal class HrvChoice(
    val id: MeasurementSource,
    val name: String,
    val source: HrvWindowSource,
    val isPermitted: () -> Boolean = { true },
)

/**
 * The sources a watch has for a night window, and which of them one uses: the wearer's choice
 * where the watch has it and it may be used, else the default, the one under
 * [MeasurementSource.RAW_SENSOR]. Once a chosen source's window failed the default stands in
 * until a setting changes ([resetFallBack]). A watch without the default measures only while
 * another source is chosen.
 */
internal class NightHrvSources(private val all: List<HrvChoice>) {

    /** Set when a chosen source's window failed. */
    @Volatile
    private var chosenFailed = false

    /** Whether the watch has any source at all. */
    val hasSource: Boolean
        get() = all.any { it.source.isAvailable }

    private val default: HrvChoice?
        get() = all.firstOrNull { it.id == MeasurementSource.RAW_SENSOR && it.source.isAvailable }

    /** The source a window starting now reads, the wearer having chosen [wanted]; null for none. */
    fun choose(wanted: MeasurementSource): HrvChoice? {
        if (chosenFailed) return default
        val choice = all.firstOrNull { it.id == wanted && it.id != MeasurementSource.RAW_SENSOR && it.source.isAvailable && it.isPermitted() }
        return choice ?: default
    }

    /** A window of [finished] ended. True when it is a chosen source that failed, the first time since [resetFallBack]. */
    fun onFinished(finished: HrvChoice): Boolean {
        val failed = finished.id != MeasurementSource.RAW_SENSOR && finished.source.lastWindowFailed
        if (!failed || chosenFailed) return false
        chosenFailed = true
        return true
    }

    fun resetFallBack() {
        chosenFailed = false
    }

    /** Drops whatever window any source still holds. */
    fun cancelAll() {
        for (choice in all) choice.source.cancel()
    }
}

/**
 * Takes the night's HRV windows: five minutes of the raw pulse signal (or a vendor's inter-beat intervals) at the
 * times [NightHrvSchedule] allows, one window at a time ([claim]). The RMSSD gates are health-calculations'
 * `HrvRmssd`.
 *
 * Source: see [NightHrvSchedule] (Plews 2013, Nuuttila 2022). PPG-derived RMSSD at night is not validated against
 * ECG: pulse rate variability approximates HRV at rest, overestimates short-term variability and agrees worse with
 * movement (Schafer & Vagedes, Int J Cardiol 2013;166:15, PMID 22809539).
 * App heuristic: no published source for [PENDING_TIMEOUT_MILLIS], [LOOKBACK_MILLIS], [TICK_MILLIS].
 */
internal class NightHrvRecorder(
    private val context: Context,
    private val store: MetricStore,
    private val debug: DebugProtocol,
    /** Whether sleep is held now (bedtime mode or detected sleep); read on the recorder's thread. */
    private val isHolding: () -> Boolean,
    /** The sources this watch has for a window, and which of them one uses. */
    private val sources: NightHrvSources,
    /** The source the wearer chose; read at each window, on the recorder's thread. */
    private val chosen: () -> MeasurementSource = { WearSettings.hrvSource(context) },
    /** Shared with the spot HRV: one window at a time reads the sensor. */
    private val claim: SensorClaim = SensorClaim(),
    /** Whether an SpO2 measurement, the night's or a spot one, shines its light now; a window waits for its end. */
    private val spo2Busy: () -> Boolean = { false },
    /** The wearer's time zone, which sets where a night begins. */
    private val zone: () -> java.time.ZoneId = java.time.ZoneId::systemDefault,
) : Recorder {

    private val wakeLock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
        .apply { setReferenceCounted(false) }

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private val tick = Runnable { onTick() }

    // Handler thread only.
    private var nextAllowedAt = 0L
    private var night = 0L
    private var startedTonight = 0
    private var windowStartedAt = 0L
    private var source: HrvChoice? = null
    /** A finished window whose source has not answered yet. */
    private var finishing = false
    private var pending: Pending? = null

    private class Pending(val startMillis: Long, val endMillis: Long, val result: NightWindowResult)

    /** Whether the watch has any source. Without one there is no HRV. */
    val hasSensor: Boolean
        get() = sources.hasSource

    override val isRunning: Boolean
        get() = thread != null

    override fun apply(plan: RecorderPlan.Plan) = setEnabled(plan.nightHrv)

    /** Starts or stops the recorder. Main thread. Does nothing without a source. */
    fun setEnabled(enabled: Boolean) {
        if (enabled && hasSensor) start() else stop()
    }

    /** The wearer changed a setting: a source that failed may be tried again. */
    fun resetFallBack() = sources.resetFallBack()

    private fun start() {
        if (thread != null) return
        val worker = HandlerThread("NightHrvRecorder").apply { start() }
        val workerHandler = Handler(worker.looper)
        thread = worker
        handler = workerHandler
        workerHandler.post {
            // A restart must not break the gap, nor reset the night's budget.
            val now = System.currentTimeMillis()
            night = NightHrvSchedule.startOfNight(now, zone())
            startedTonight = store.since(WearMetrics.HRV, night - 1, KEPT_LOOKBACK_ROWS).count { !it.daytime && it.epochMillis >= night }
            store.since(WearMetrics.HRV, System.currentTimeMillis() - NightHrvSchedule.MIN_GAP_MILLIS, GAP_LOOKBACK_ROWS).lastOrNull { !it.daytime }?.let { nextAllowedAt = NightHrvSchedule.nextStartAfter(it.epochMillis, spoiled = false) }
            workerHandler.postDelayed(tick, TICK_MILLIS)
        }
        Log.i(TAG, "Night HRV on")
    }

    override fun stop() {
        val worker = thread ?: return
        handler?.removeCallbacks(tick)
        handler?.post {
            endWindow()
            pending = null
        }
        worker.quitSafely()
        thread = null
        handler = null
        Log.i(TAG, "Night HRV off")
    }

    private fun onTick() {
        val workerHandler = handler ?: return
        val now = System.currentTimeMillis()
        finishPending(now)
        if (windowStartedAt != 0L) {
            when {
                !isHolding() -> {
                    Log.i(TAG, "Window dropped: sleep no longer held")
                    debug.event("NightHrv", "window_dropped", "why" to "hold_ended")
                    endWindow()
                }
                now - windowStartedAt >= NightHrv.WINDOW_MILLIS -> completeWindow(now)
            }
        } else if (!finishing && isHolding() && NightHrvSchedule.mayStart(recentMinutes(now), now, nextAllowedAt, tonightCount(now))) {
            beginWindow(now)
        }
        val delay = if (windowStartedAt != 0L) WINDOW_TICK_MILLIS else TICK_MILLIS
        workerHandler.postDelayed(tick, delay)
    }

    /** Windows started in the night [now] belongs to; a new night starts the count again. */
    private fun tonightCount(now: Long): Int {
        val current = NightHrvSchedule.startOfNight(now, zone())
        if (current != night) {
            night = current
            startedTonight = 0
        }
        return startedTonight
    }

    private fun recentMinutes(now: Long): List<WearLinkProtocol.SleepMinute> =
        store.since(WearMetrics.SLEEP_MINUTES, now - LOOKBACK_MILLIS, LOOKBACK_ROWS)

    private fun beginWindow(now: Long) {
        val choice = sources.choose(chosen()) ?: return
        val workerHandler = handler ?: return
        // A spot HRV holds the sensor, or a night SpO2 measurement shines its light: the next tick tries again.
        if (spo2Busy() || !claim.take(CLAIM)) return
        val started = choice.source.begin(workerHandler, now)
        nextAllowedAt = NightHrvSchedule.nextStartAfter(now, spoiled = !started)
        if (!started) {
            claim.release(CLAIM)
            return
        }
        source = choice
        windowStartedAt = now
        startedTonight++
        wakeLock.acquire(NightHrv.WINDOW_MILLIS + WAKE_LOCK_SLACK_MILLIS)
        Log.i(TAG, "Window started")
        debug.event("NightHrv", "window_started", "source" to choice.name, "tonight" to startedTonight)
    }

    /** Ends the window and queues its result until the movement rows can judge it. */
    private fun completeWindow(now: Long) {
        val started = windowStartedAt
        val finished = source ?: return
        source = null
        windowStartedAt = 0L
        finishing = true
        finished.source.finish(now) { result ->
            finishing = false
            claim.release(CLAIM)
            if (sources.onFinished(finished)) {
                Log.w(TAG, "The chosen source failed, the next windows use the default")
                debug.event("NightHrv", "fallback", "startedAt" to started)
            }
            if (wakeLock.isHeld) wakeLock.release()
            if (result.isEmpty) {
                Log.i(TAG, "Window gave no value")
                debug.event("NightHrv", "window_dropped", "why" to "no_value", "startedAt" to started)
                nextAllowedAt = NightHrvSchedule.nextStartAfter(started, spoiled = true)
                return@finish
            }
            pending = Pending(started, now, result)
            finishPending(now)
        }
    }

    private fun endWindow() {
        source?.source?.cancel()
        source = null
        if (finishing) {
            sources.cancelAll()
            finishing = false
        }
        if (wakeLock.isHeld) wakeLock.release()
        windowStartedAt = 0L
        claim.release(CLAIM)
    }

    /** Stores the waiting result once the rows covering it show a still arm; drops it when they do not. */
    private fun finishPending(now: Long) {
        val waiting = pending ?: return
        val rows = store.since(WearMetrics.SLEEP_MINUTES, waiting.startMillis - LOOKBACK_MILLIS, LOOKBACK_ROWS)
        if (!NightHrvSchedule.covers(rows, waiting.endMillis)) {
            if (now - waiting.endMillis > PENDING_TIMEOUT_MILLIS) {
                pending = null
                Log.i(TAG, "Window dropped: no movement rows for it")
                debug.event("NightHrv", "window_dropped", "why" to "no_rows", "startedAt" to waiting.startMillis)
            }
            return
        }
        pending = null
        if (!NightHrvSchedule.wasStill(rows, waiting.startMillis, waiting.endMillis)) {
            nextAllowedAt = NightHrvSchedule.nextStartAfter(waiting.startMillis, spoiled = true)
            Log.i(TAG, "Window dropped: the arm moved")
            debug.event("NightHrv", "window_dropped", "why" to "movement", "startedAt" to waiting.startMillis)
            return
        }
        val hrv = waiting.result.hrv
        if (hrv != null) {
            val rmssd10 = Math.round(hrv.rmssdMillis * 10).toInt()
            store.put(WearMetrics.HRV, WearLinkProtocol.HrvWindow(waiting.startMillis, rmssd10, hrv.beatCount))
            store.prune(WearMetrics.HRV, now)
        }
        val breaths = waiting.result.breathsPerMinute
        if (breaths != null) {
            val breaths10 = Math.round(breaths * 10).toInt()
                .coerceIn(WearLinkProtocol.MIN_BREATHS10, WearLinkProtocol.MAX_BREATHS10)
            store.put(WearMetrics.RESPIRATORY_RATE, WearLinkProtocol.RespiratoryWindow(waiting.startMillis, breaths10, waiting.result.breathingRoutes))
            store.prune(WearMetrics.RESPIRATORY_RATE, now)
        }
        Log.i(TAG, "Window stored (${hrv?.beatCount ?: 0} beats)")
        debug.event(
            "NightHrv", "window_stored",
            "startedAt" to waiting.startMillis, "rmssd" to hrv?.rmssdMillis, "beats" to hrv?.beatCount,
            "rr" to breaths, "rrRoutes" to waiting.result.breathingRoutes,
        )
    }

    private companion object {
        const val TAG = "NightHrvRecorder"
        const val WAKE_LOCK_TAG = "OpenWatch:nightHrv"

        /** The night window's name on [SensorClaim]. */
        const val CLAIM = "night"

        const val TICK_MILLIS = 30_000L

        /** Rows read at a start to find the last night window, daytime ones among them. */
        const val GAP_LOOKBACK_ROWS = 40
        const val WINDOW_TICK_MILLIS = 10_000L

        /** Covers the source's wait for its last points after the window. */
        const val WAKE_LOCK_SLACK_MILLIS = 60_000L

        /** Rows read to judge a start or a window: the 10 still minutes plus a window and slack. */
        const val LOOKBACK_MILLIS = 30L * 60 * 1000
        const val LOOKBACK_ROWS = 40

        /** A night holds at most [NightHrvSchedule.MAX_WINDOWS_PER_NIGHT] rows; this reads them all, daytime rows too. */
        const val KEPT_LOOKBACK_ROWS = 200

        /** The movement rows close within 150 s; after this the window is given up. */
        const val PENDING_TIMEOUT_MILLIS = 8L * 60 * 1000
    }
}
