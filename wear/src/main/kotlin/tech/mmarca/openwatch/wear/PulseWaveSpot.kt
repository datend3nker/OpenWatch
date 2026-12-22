package tech.mmarca.openwatch.wear

import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import tech.mmarca.healthcalculations.signal.PulseWaveFeatures
import tech.mmarca.openwatch.wear.sources.RawPpgWindowSource
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/**
 * The "measure now" pulse-wave window ([SpotKind.PULSE_WAVE]): the wearer sits still and the watch reads
 * [OnDemandPulseWave.WINDOW_MILLIS] of raw PPG, for the comparison with a cuff reading on the phone. It first gives the arm
 * up to [OnDemandPulseWave.REST_WAIT_MILLIS] to come to rest ([PulseWaveSchedule.atRest]), ends at once on movement or a
 * lost contact, and keeps the window's features as a pulse-wave row flagged on demand. It shares [claim] with the log's
 * windows and the night's: one reads the sensor at a time. What it shows is its progress and the pulse the window had,
 * never a blood pressure; the row's features are not shown.
 */
internal class PulseWaveSpot(
    private val source: () -> RawPpgWindowSource?,
    private val heartRate: () -> SpotSensor<LiveHeartRate.Reading>?,
    private val motion: () -> SpotSensor<Motion>?,
    private val claim: SensorClaim,
    /** Whether a sleep hold, an SpO2 measurement or the like needs the watch quiet now. */
    private val busy: () -> Boolean,
    /** Keeps the row for the phone; whether it was kept. */
    private val keep: (WearLinkPulseWave) -> Boolean,
    private val debug: DebugProtocol,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The accelerometer's clock ([Motion.timeMillis]): elapsed realtime, not the epoch the raw window and its row are in. */
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    /** The window's and the wait's lengths; theirs, but in a test. */
    private val windowMillis: Long = OnDemandPulseWave.WINDOW_MILLIS,
    private val restWaitMillis: Long = OnDemandPulseWave.REST_WAIT_MILLIS,
    private val tickMillis: Long = SPOT_TICK_MILLIS,
) {

    /** Runs the window, [send]ing its progress; its end is the one [SpotEvent.Result] or [SpotEvent.Failed]. */
    suspend fun run(send: suspend (SpotEvent) -> Unit): SpotEvent {
        val raw = source()?.takeIf { it.isAvailable } ?: return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
        if (busy() || !claim.take(CLAIM)) return SpotEvent.Failed(SpotFailure.BUSY)
        val worker = HandlerThread("SpotPulseWave").apply { start() }
        val handler = Handler(worker.looper)
        val moves = MotionTrace()
        var contactLost = false
        val pulse = heartRate()?.listen { if (it == LiveHeartRate.Reading.NoContact) contactLost = true }
        val stillness = motion()?.listen(moves::add)
        try {
            if (stillness == null) return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
            send(SpotEvent.Progress(0f, SpotHint.REST))
            waitForRest(moves, { contactLost }, send)?.let { return SpotEvent.Failed(it) }
            val started = clock()
            val startedElapsed = elapsed()
            if (!onHandler(handler) { raw.begin(handler, started) }) return SpotEvent.Failed(SpotFailure.FAILED)
            contactLost = false
            during(started, moves, { contactLost }, send)?.let { return SpotEvent.Failed(it) }
            val window = onHandler(handler) { raw.takeWindow() } ?: return SpotEvent.Failed(SpotFailure.NO_SIGNAL)
            return finish(started, startedElapsed, window.timesMillis, window.values, moves)
        } finally {
            pulse?.close()
            stillness?.close()
            handler.post { raw.cancel() }
            worker.quitSafely()
            claim.release(CLAIM)
        }
    }

    // The failure that ended the wait, or null once the arm has rested.
    private suspend fun waitForRest(moves: MotionTrace, contactLost: () -> Boolean, send: suspend (SpotEvent) -> Unit): SpotFailure? {
        val waitStarted = clock()
        while (true) {
            val (times, magnitudes) = moves.snapshot()
            when {
                contactLost() -> return SpotFailure.OFF_BODY
                busy() -> return SpotFailure.BUSY
                PulseWaveSchedule.atRest(times, magnitudes) -> return null
                clock() - waitStarted >= restWaitMillis -> return SpotFailure.MOVED
            }
            send(SpotEvent.Progress(0f, SpotHint.REST))
            delay(tickMillis)
        }
    }

    // The failure that cut the window short, or null at its end.
    private suspend fun during(
        started: Long,
        moves: MotionTrace,
        contactLost: () -> Boolean,
        send: suspend (SpotEvent) -> Unit,
    ): SpotFailure? {
        while (true) {
            val elapsed = clock() - started
            if (elapsed >= windowMillis) return null
            val (times, magnitudes) = moves.snapshot()
            when {
                contactLost() -> return SpotFailure.OFF_BODY
                busy() -> return SpotFailure.BUSY
                OnDemandPulseWave.movingNow(times, magnitudes) -> return SpotFailure.MOVED
            }
            send(SpotEvent.Progress((elapsed.toFloat() / windowMillis).coerceIn(0f, 1f)))
            delay(tickMillis)
        }
    }

    private fun finish(started: Long, startedElapsed: Long, times: DoubleArray, values: DoubleArray, moves: MotionTrace): SpotEvent {
        val (allTimes, allMagnitudes) = moves.snapshot()
        // Only the window's own readings judge it; the wait for rest was judged before.
        val from = allTimes.indexOfFirst { it >= startedElapsed }.takeIf { it >= 0 } ?: allTimes.size
        val moveTimes = allTimes.copyOfRange(from, allTimes.size)
        val magnitudes = allMagnitudes.copyOfRange(from, allMagnitudes.size)
        if (moveTimes.isEmpty() || Stillness.moved(moveTimes, magnitudes)) {
            debug.dumpPpgWindow(started, times, values, null, "moved")
            return SpotEvent.Failed(SpotFailure.MOVED)
        }
        val level = PulseWaveSchedule.motionLevel(moveTimes, magnitudes)
        val diagnosis = PulseWaveFeatures.diagnose(times, values, motionLevel = level)
        val features = diagnosis.window
        if (features == null) {
            debug.dumpPpgWindow(started, times, values, level, diagnosis.rejection?.name?.lowercase() ?: "no_value")
            debug.pulseWaveRejected(TAG, diagnosis)
            return SpotEvent.Failed(SpotFailure.NO_SIGNAL)
        }
        // "stored" only once the row is in: a refused write is no result for the wearer either.
        val stored = keep(PulseWaveRow.of(started, features, level, onDemand = true))
        debug.dumpPpgWindow(started, times, values, level, if (stored) "stored" else "write_failed")
        if (!stored) return SpotEvent.Failed(SpotFailure.FAILED)
        debug.event(TAG, "window_stored", "beats" to features.usableBeats, "detected" to features.detectedBeats, "confidence" to features.confidencePercent)
        return SpotEvent.Result(
            (MILLIS_PER_MINUTE / features.intervalMillis).roundToInt().toDouble(),
            confidencePercent = features.confidencePercent,
        )
    }

    /** [block]'s answer, run on [handler]'s thread, where a window's source takes its calls. */
    private suspend fun <T> onHandler(handler: Handler, block: () -> T): T =
        suspendCancellableCoroutine { done -> handler.post { if (done.isActive) done.resume(block()) } }

    private companion object {
        const val TAG = "PulseWaveSpot"
        const val CLAIM = "pulseWaveSpot"
        const val MILLIS_PER_MINUTE = 60_000.0
    }
}

private const val SPOT_TICK_MILLIS = 500L
