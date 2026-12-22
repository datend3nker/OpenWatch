package tech.mmarca.openwatch.wear

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import java.time.ZoneId
import tech.mmarca.healthcalculations.signal.PulseWaveFeatures
import tech.mmarca.healthcalculations.signal.PulseWaveReliability
import tech.mmarca.openwatch.wear.sources.RawPpgWindowSource

/**
 * The pulse-wave log: while the wearer has switched it on and the arm is still, a 30 second window of the
 * raw PPG every 15 minutes in the daytime ([PulseWaveSchedule]), its features worked out here
 * (health-calculations' [PulseWaveFeatures]) and one small row kept per window ([WearMetrics.PULSE_WAVE], four
 * weeks) for the phone to fetch. The raw samples are never kept. Nothing is shown and nothing goes to Health
 * Connect: the rows are for a later comparison with a cuff.
 *
 * The raw signal gets light only while the heart rate sensor runs, so the window keeps it registered beside
 * the raw one, as a spot HRV does. A window is dropped, and never kept, when the watch lost contact with the
 * skin, when the accelerometer says the arm moved ([Stillness]) or when the features come back null. It shares
 * [claim] with the night's and the spot HRV windows: one window at a time reads the sensor.
 *
 * Source: second-derivative and contour features of the PPG pulse follow Takazawa et al., Hypertension 1998;32:365
 * (doi:10.1161/01.hyp.32.2.365) and Millasseau et al., J Hypertens 2006;24:1449
 * (doi:10.1097/01.hjh.0000239277.05068.87), both finger PPG at a higher sampling rate than the watch's 25 Hz;
 * Charlton et al., Am J Physiol Heart Circ Physiol 2022;322:H493 (doi:10.1152/ajpheart.00392.2021) is the review.
 * App heuristic: no published source for the window length and rhythm in [PulseWaveSchedule], nor for the
 * signal-quality gates in health-calculations' `PulseWaveFeatures`.
 */
internal class PulseWaveRecorder(
    context: Context,
    private val store: MetricStore,
    private val debug: DebugProtocol,
    /** The raw PPG of the log's windows; null where the watch has none. */
    private val source: RawPpgWindowSource?,
    /** The heart rate sensor, kept registered beside the raw one and watched for contact; null without one. */
    private val heartRate: () -> SpotSensor<LiveHeartRate.Reading>?,
    private val motion: () -> SpotSensor<Motion>?,
    private val claim: SensorClaim,
    /** Whether a sleep hold, an SpO2 measurement or the like needs the watch quiet now; read on the recorder's thread. */
    private val busy: () -> Boolean = { false },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val clock: () -> Long = System::currentTimeMillis,
) : Recorder {

    private val wakeLock = (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
        .apply { setReferenceCounted(false) }

    @Volatile private var thread: HandlerThread? = null
    @Volatile private var handler: Handler? = null

    // The tick of the worker now running; a tick left over from an earlier worker acts on nothing.
    @Volatile private var tick: Runnable? = null

    // Handler thread only.
    // Kept across a stop and a start: a try that kept no row still spaces the next one and counts for the day.
    @Volatile private var lastStartMillis: Long? = null
    @Volatile private var startsToday = 0
    private var dayStartMillis = 0L
    private var windowStartedAt = 0L

    // When the wait for the arm's rest began, 0 when not waiting. Handler thread only.
    private var waitingSince = 0L
    @Volatile private var contactLost = false
    private var heartRateHandle: AutoCloseable? = null
    private var motionHandle: AutoCloseable? = null
    private val moves = MotionTrace()

    /** Whether the watch has the raw PPG. Without it there is nothing to log. */
    val hasSensor: Boolean
        get() = source?.isAvailable == true

    override val isRunning: Boolean
        get() = thread != null

    override fun apply(plan: RecorderPlan.Plan) = setEnabled(plan.pulseWave)

    /** Starts or stops the recorder. Main thread. Does nothing without a source. */
    fun setEnabled(enabled: Boolean) {
        if (enabled && hasSensor) start() else stop()
    }

    private fun start() {
        if (thread != null) return
        val worker = HandlerThread("PulseWaveRecorder").apply { start() }
        val workerHandler = Handler(worker.looper)
        val workerTick = object : Runnable {
            override fun run() = onTick(workerHandler, this)
        }
        thread = worker
        handler = workerHandler
        tick = workerTick
        workerHandler.post {
            // A restart must not break the interval, nor lose the day's count.
            val now = clock()
            val day = PulseWaveSchedule.dayStartMillis(now, zone())
            if (day != dayStartMillis) startsToday = 0
            dayStartMillis = day
            val today = store.since(WearMetrics.PULSE_WAVE, dayStartMillis, DAY_ROWS_LIMIT)
            // The stored rows only restore what a restart of the process lost; tries of this one count more.
            startsToday = maxOf(startsToday, today.count { !it.onDemand })
            lastStartMillis = maxOf(lastStartMillis ?: 0L, store.latest(WearMetrics.PULSE_WAVE)?.epochMillis ?: 0L).takeIf { it != 0L }
            workerHandler.postDelayed(workerTick, TICK_MILLIS)
        }
        debug.event(TAG, "on")
    }

    override fun stop() {
        val worker = thread ?: return
        tick?.let { handler?.removeCallbacks(it) }
        handler?.post { endWindow() }
        worker.quitSafely()
        thread = null
        handler = null
        tick = null
        debug.event(TAG, "off")
    }

    private fun onTick(workerHandler: Handler, self: Runnable) {
        if (handler !== workerHandler) return
        val now = clock()
        if (waitingSince != 0L) {
            waitForRest(now)
        } else if (windowStartedAt != 0L) {
            if (busy()) {
                debug.event(TAG, "window_dropped", "why" to "busy")
                endWindow()
            } else if (now - windowStartedAt >= PulseWaveSchedule.WINDOW_MILLIS) {
                completeWindow(now)
            }
        } else {
            val day = PulseWaveSchedule.dayStartMillis(now, zone())
            if (day != dayStartMillis) {
                dayStartMillis = day
                startsToday = 0
            }
            if (!busy() && PulseWaveSchedule.mayStart(now, zone(), lastStartMillis, startsToday)) startWaiting(now)
        }
        workerHandler.postDelayed(self, if (windowStartedAt != 0L || waitingSince != 0L) WINDOW_TICK_MILLIS else TICK_MILLIS)
    }

    // The light starts only on an arm that has rested: a window begun at the interval's end met a moving arm in
    // nearly every try of an ordinary day and was dropped, so the log stayed empty. A wait that found no rest
    // spends no window and asks again after [PulseWaveSchedule.RETRY_MILLIS].
    private fun startWaiting(now: Long) {
        moves.clear()
        motionHandle = motion()?.listen(moves::add)
        if (motionHandle == null) return beginWindow(now)
        waitingSince = now
    }

    private fun waitForRest(now: Long) {
        val (times, magnitudes) = moves.snapshot()
        when {
            busy() || !PulseWaveSchedule.mayStart(now, zone(), lastStartMillis, startsToday) -> stopWaiting()
            PulseWaveSchedule.atRest(times, magnitudes) -> {
                stopWaiting()
                beginWindow(now)
            }
            now - waitingSince >= PulseWaveSchedule.WAIT_MILLIS -> {
                stopWaiting()
                lastStartMillis = now - (PulseWaveSchedule.INTERVAL_MILLIS - PulseWaveSchedule.RETRY_MILLIS)
                debug.event(TAG, "wait_expired")
            }
        }
    }

    private fun stopWaiting() {
        motionHandle?.close()
        motionHandle = null
        waitingSince = 0L
    }

    private fun beginWindow(now: Long) {
        val raw = source ?: return
        val workerHandler = handler ?: return
        if (!claim.take(CLAIM)) return
        // Every try counts and spaces the next one, so a source that keeps failing does not run the light all day.
        lastStartMillis = now
        startsToday++
        contactLost = false
        moves.clear()
        heartRateHandle = heartRate()?.listen { if (it == LiveHeartRate.Reading.NoContact) contactLost = true }
        motionHandle = motion()?.listen(moves::add)
        if (!raw.begin(workerHandler, now)) {
            closeListeners()
            claim.release(CLAIM)
            debug.event(TAG, "window_dropped", "why" to "refused")
            return
        }
        windowStartedAt = now
        wakeLock.acquire(PulseWaveSchedule.WINDOW_MILLIS + WAKE_LOCK_SLACK_MILLIS)
        debug.event(TAG, "window_started")
    }

    private fun completeWindow(now: Long) {
        val started = windowStartedAt
        val raw = source?.takeWindow()
        val lost = contactLost
        val (times, magnitudes) = moves.snapshot()
        endWindow()
        if (raw == null) return drop("no_samples")
        if (lost) {
            debug.dumpPpgWindow(started, raw.timesMillis, raw.values, null, "no_contact")
            return drop("no_contact")
        }
        if (times.isEmpty() || Stillness.moved(times, magnitudes)) {
            debug.dumpPpgWindow(started, raw.timesMillis, raw.values, null, "movement")
            return drop("movement")
        }
        val level = PulseWaveSchedule.motionLevel(times, magnitudes)
        val diagnosis = PulseWaveFeatures.diagnose(raw.timesMillis, raw.values, motionLevel = level)
        val features = diagnosis.window
        // The daytime log keeps only good windows; a window the wearer asked for is kept with its confidence.
        val weak = features?.reliability == PulseWaveReliability.LOW
        if (features == null) {
            debug.dumpPpgWindow(started, raw.timesMillis, raw.values, level, diagnosis.rejection?.name?.lowercase() ?: "no_value")
            debug.pulseWaveRejected(TAG, diagnosis)
            return drop("no_value")
        }
        if (weak) {
            debug.dumpPpgWindow(started, raw.timesMillis, raw.values, level, "low_confidence")
            return drop("low_confidence")
        }
        // "stored" only once the row is in: a refused write is its own outcome.
        val stored = store.put(WearMetrics.PULSE_WAVE, PulseWaveRow.of(started, features, level))
        debug.dumpPpgWindow(started, raw.timesMillis, raw.values, level, if (stored) "stored" else "write_failed")
        if (!stored) return drop("write_failed")
        store.prune(WearMetrics.PULSE_WAVE, now)
        debug.event(TAG, "window_stored", "beats" to features.usableBeats, "detected" to features.detectedBeats)
    }

    private fun drop(why: String) = debug.event(TAG, "window_dropped", "why" to why)

    private fun endWindow() {
        stopWaiting()
        // Only a window this recorder began is its to cancel: the source is shared with the spot measurement.
        if (windowStartedAt != 0L) source?.cancel()
        closeListeners()
        if (wakeLock.isHeld) wakeLock.release()
        windowStartedAt = 0L
        claim.release(CLAIM)
    }

    private fun closeListeners() {
        heartRateHandle?.close()
        motionHandle?.close()
        heartRateHandle = null
        motionHandle = null
    }

    /** The accelerometer's readings through one window, from its sensor thread, read once at the end. */
    private class MotionTrace {
        private val times = ArrayList<Long>()
        private val magnitudes = ArrayList<Double>()

        @Synchronized
        fun add(motion: Motion) {
            if (times.size >= MAX_MOTION_READINGS) {
                // Waiting for rest: only the latest readings matter, so the oldest go.
                times.subList(0, MAX_MOTION_READINGS / 2).clear()
                magnitudes.subList(0, MAX_MOTION_READINGS / 2).clear()
            }
            times += motion.timeMillis
            magnitudes += motion.magnitude
        }

        @Synchronized
        fun clear() {
            times.clear()
            magnitudes.clear()
        }

        /** Both arrays from one moment, so they are as long as each other. */
        @Synchronized
        fun snapshot(): Pair<LongArray, DoubleArray> = times.toLongArray() to magnitudes.toDoubleArray()
    }

    private companion object {
        const val TAG = "PulseWave"
        const val WAKE_LOCK_TAG = "OpenWatch:pulseWave"

        /** Rows of one day read back to count the automatic ones: on-demand rows come among them, so the limit is far over the schedule's cap. */
        const val DAY_ROWS_LIMIT = 1000

        /** The log's name on [SensorClaim]. */
        const val CLAIM = "pulseWave"

        const val TICK_MILLIS = 30_000L
        const val WINDOW_TICK_MILLIS = 5_000L
        const val WAKE_LOCK_SLACK_MILLIS = 30_000L

        /** 30 seconds of the accelerometer at its normal rate is a few hundred readings. */
        const val MAX_MOTION_READINGS = 3_000
    }
}
