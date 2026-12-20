package tech.mmarca.openwatch.wear

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.healthcalculations.signal.EcgHeartRate
import tech.mmarca.openwatch.wear.sources.BodyCompositionReading
import tech.mmarca.openwatch.wear.sources.EcgSample
import tech.mmarca.openwatch.wear.sources.HrvWindowSource
import tech.mmarca.openwatch.wear.sources.SourceFailure
import tech.mmarca.openwatch.wear.sources.Spo2Reading
import tech.mmarca.openwatch.wear.sources.SpotSource
import tech.mmarca.openwatch.wearlink.WearLinkEcg
import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording
import tech.mmarca.openwatch.wearlink.WearLinkEntry

/**
 * The spot measurements the wearer starts by hand ([SpotKind]), built once
 * in [WearGraph] over the sources it hands in, so no screen opens a sensor:
 * the heart rate through [LiveHeartRate.listen], for the HRV a window of its
 * own ([HrvWindowSource]: the single beats of a heart-beat sensor, the raw
 * pulse signal, or the Samsung platform's intervals) with the accelerometer
 * beside it, the barometer once a second for the air pressure, and the
 * Samsung platform's SpO2 tracker for the blood oxygen, a source of its own
 * beside the night's. Each source is asked for when a measurement starts, off
 * the main thread, and is null where the watch lacks its sensor.
 *
 * [run] holds a partial wake lock of its own for as long as a measurement
 * lasts, so it ends with its reading even when the screen goes off. A heart
 * rate, an HRV and a blood oxygen are logged as entries measured on the watch
 * ([EntryLog], flag `m`); the air pressure is shown, not kept.
 */
internal class SpotMeasurements(
    context: Context,
    private val heartRate: () -> SpotSensor<LiveHeartRate.Reading>?,
    /** A window of the HRV's beats on this watch, chosen when it starts; null without a source. */
    private val hrvWindows: () -> HrvWindowSource?,
    /** The accelerometer, by which an HRV is kept only from a still arm; null without one. */
    private val motion: () -> SpotSensor<Motion>?,
    /** Shared with the night's HRV windows: one of the two at a time. */
    private val hrvClaim: SensorClaim,
    private val pressure: () -> SpotSensor<Float>?,
    /** The SpO2 tracker of the Samsung platform, its spot's own instance; null on a watch without it. */
    private val spo2: () -> SpotSource<Spo2Reading>? = { null },
    /** Shared with the night's SpO2 measurements: the platform starts its tracker for the first reader only. */
    private val spo2Claim: SensorClaim = SensorClaim(),
    private val spo2Granted: () -> Boolean = { false },
    /** The Samsung platform's ECG tracker; null on a watch without it. */
    private val ecg: () -> SpotSource<EcgSample>? = { null },
    /** The Samsung platform's body composition tracker for [BodyProfile]'s wearer; null on a watch without it. */
    private val bodyComposition: (BodyProfile) -> SpotSource<BodyCompositionReading>? = { null },
    /** The wearer as the phone sent them: height, weight, year of birth and sex, or null while one is missing. */
    private val profile: () -> BodyProfile? = { null },
    /** The grant the platform checks for its ECG and body composition trackers. */
    private val additionalGranted: () -> Boolean = { false },
    private val heartRateGranted: () -> Boolean,
    /** The "measure now" pulse-wave window; null on a watch without the raw pulse signal. */
    private val pulseWaveSpot: PulseWaveSpot? = null,
    private val entries: EntryLog,
    /** Keeps an ECG for the phone, its trace before the recording; false when the write failed. */
    private val keepEcg: (WearLinkEcgRecording, List<WearLinkEcgChunk>) -> Boolean = { _, _ -> false },
    /**
     * Whether the paired phone may know the lean mass and body water entries: false only for a phone whose hello
     * said it does not (an unknown phone is taken to, as it skips what it does not know); such a phone is not
     * sent them, so its later update brings no loss.
     */
    private val phoneTakesBodyComposition: () -> Boolean = { true },
    private val debug: DebugProtocol,
    /** How long a measurement of a kind may take, milliseconds; its own limit but in a test. */
    private val limitMillis: (SpotKind) -> Long = { it.seconds * MILLIS_PER_SECOND },
    /** How long an HRV window's source may take to hand its result over once the window ends. */
    private val resultWaitMillis: Long = RESULT_WAIT_MILLIS,
) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val running = AtomicInteger()

    /** Whether a measurement runs now. */
    val isRunning: Boolean get() = running.get() > 0

    /**
     * Runs one measurement of [kind]: [SpotEvent.Live] and [SpotEvent.Waiting]
     * while it runs, then one [SpotEvent.Result] or [SpotEvent.Failed], and the
     * flow ends. Cancelling the collection stops it and lets go of the sensor.
     */
    fun run(kind: SpotKind): Flow<SpotEvent> = channelFlow {
        val lock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)?.apply {
            setReferenceCounted(false)
            acquire(limitMillis(kind) + resultWaitMillis + WAKE_LOCK_MARGIN_MILLIS)
        }
        debug.event(TAG, "start", "kind" to kind.name)
        running.incrementAndGet()
        try {
            val end = when (kind) {
                SpotKind.HEART_RATE -> heartRate(kind)
                SpotKind.HRV -> hrv(kind)
                SpotKind.AIR_PRESSURE -> airPressure(kind)
                SpotKind.SPO2 -> spo2(kind)
                SpotKind.ECG -> ecg(kind)
                SpotKind.BODY_COMPOSITION -> bodyComposition(kind)
                SpotKind.PULSE_WAVE -> pulseWave()
            }
            if (end is SpotEvent.Result) keep(kind, end)
            debug.event(TAG, "end", "kind" to kind.name, "outcome" to ((end as? SpotEvent.Failed)?.failure?.name ?: "result"))
            send(end)
        } finally {
            running.decrementAndGet()
            if (lock?.isHeld == true) lock.release()
        }
    }.flowOn(Dispatchers.IO)

    /** The pulse once [SpotRules.settledHeartRate] settles it, within the kind's time. */
    private suspend fun ProducerScope<SpotEvent>.heartRate(kind: SpotKind): SpotEvent {
        val sensor = heartRate() ?: return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
        if (!heartRateGranted()) return SpotEvent.Failed(SpotFailure.PERMISSION_DENIED)
        val readings = Channel<LiveHeartRate.Reading>(Channel.UNLIMITED)
        val handle = sensor.listen { readings.trySend(it) } ?: return SpotEvent.Failed(SpotFailure.FAILED)
        try {
            val bpms = ArrayList<Int>()
            var offBody = false
            val settled = withTimeoutOrNull(limitMillis(kind)) {
                for (reading in readings) {
                    when (reading) {
                        is LiveHeartRate.Reading.Sample -> {
                            offBody = false
                            bpms += reading.sample.bpm
                            send(SpotEvent.Live(reading.sample.bpm.toDouble()))
                        }
                        LiveHeartRate.Reading.NoContact -> {
                            offBody = true
                            send(SpotEvent.Waiting(offBody = true))
                        }
                        LiveHeartRate.Reading.Unreliable -> send(SpotEvent.Waiting(offBody = false))
                    }
                    SpotRules.settledHeartRate(bpms)?.let { return@withTimeoutOrNull it }
                }
                null
            }
            return settled?.let { SpotEvent.Result(it) }
                ?: SpotEvent.Failed(if (offBody) SpotFailure.OFF_BODY else SpotFailure.NO_SIGNAL)
        } finally {
            handle.close()
        }
    }

    /**
     * The RMSSD of the kind's whole window of beats from [hrvWindows], kept only from a still
     * arm ([Stillness]). The heart rate sensor stays registered for the window: it keeps the LEDs
     * lit for the raw pulse signal, and its pulse is the live value. A night's HRV window that
     * holds the sensor ([hrvClaim]) comes first; the spot then says the watch is busy.
     */
    private suspend fun ProducerScope<SpotEvent>.hrv(kind: SpotKind): SpotEvent {
        val source = hrvWindows() ?: return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
        if (!heartRateGranted()) return SpotEvent.Failed(SpotFailure.PERMISSION_DENIED)
        if (!hrvClaim.take(CLAIM)) return SpotEvent.Failed(SpotFailure.BUSY)
        val worker = HandlerThread("SpotHrv").apply { start() }
        val handler = Handler(worker.looper)
        val pulses = Channel<LiveHeartRate.Reading>(Channel.UNLIMITED)
        val pulse = heartRate()?.listen { pulses.trySend(it) }
        val moves = MotionTrace()
        val stillness = motion()?.listen(moves::add)
        try {
            if (!onHandler(handler) { source.begin(handler, System.currentTimeMillis()) }) return SpotEvent.Failed(SpotFailure.FAILED)
            var offBody = false
            withTimeoutOrNull(limitMillis(kind)) {
                for (reading in pulses) {
                    offBody = reading == LiveHeartRate.Reading.NoContact
                    send(
                        when (reading) {
                            is LiveHeartRate.Reading.Sample -> SpotEvent.Live(reading.sample.bpm.toDouble())
                            LiveHeartRate.Reading.NoContact -> SpotEvent.Waiting(offBody = true)
                            LiveHeartRate.Reading.Unreliable -> SpotEvent.Waiting(offBody = false)
                        },
                    )
                }
            }
            val end = System.currentTimeMillis()
            val window = withTimeoutOrNull(resultWaitMillis) {
                suspendCancellableCoroutine { done -> handler.post { source.finish(end) { if (done.isActive) done.resume(it) } } }
            }
            val hrv = window?.hrv
            return when {
                stillness != null && moves.moved() -> SpotEvent.Failed(SpotFailure.MOVED)
                hrv == null || hrv.beatCount < SpotRules.HRV_MIN_CLEAN_BEATS -> SpotEvent.Failed(if (offBody) SpotFailure.OFF_BODY else SpotFailure.NO_SIGNAL)
                else -> SpotEvent.Result(hrv.rmssdMillis)
            }
        } finally {
            pulse?.close()
            stillness?.close()
            handler.post { source.cancel() }
            worker.quitSafely()
            hrvClaim.release(CLAIM)
        }
    }

    private suspend fun ProducerScope<SpotEvent>.pulseWave(): SpotEvent {
        val spot = pulseWaveSpot ?: return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
        if (!heartRateGranted()) return SpotEvent.Failed(SpotFailure.PERMISSION_DENIED)
        return spot.run { send(it) }
    }

    /** [block]'s answer, run on [handler]'s thread, where a window's source takes its calls. */
    private suspend fun <T> onHandler(handler: Handler, block: () -> T): T =
        suspendCancellableCoroutine { done -> handler.post { if (done.isActive) done.resume(block()) } }

    /** The mean of the first [SpotRules.PRESSURE_READINGS] readings, with the altitude they stand for. */
    private suspend fun ProducerScope<SpotEvent>.airPressure(kind: SpotKind): SpotEvent {
        val sensor = pressure() ?: return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
        val readings = Channel<Float>(Channel.UNLIMITED)
        val handle = sensor.listen { readings.trySend(it) } ?: return SpotEvent.Failed(SpotFailure.FAILED)
        try {
            val hectopascals = ArrayList<Float>()
            withTimeoutOrNull(limitMillis(kind)) {
                for (reading in readings) {
                    hectopascals += reading
                    send(SpotEvent.Live(reading.toDouble()))
                    if (hectopascals.size >= SpotRules.PRESSURE_READINGS) break
                }
            }
            val air = SpotRules.airPressure(hectopascals) ?: return SpotEvent.Failed(SpotFailure.NO_SIGNAL)
            return SpotEvent.Result(air.hectopascals, secondary = air.altitudeMetres)
        } finally {
            handle.close()
        }
    }

    /**
     * The first completed reading of the platform's SpO2 tracker since the start, within the
     * kind's time; a moving arm with no reading is [SpotFailure.MOVED]. A night's measurement that
     * holds the tracker ([spo2Claim]) comes first; the spot then says the watch is busy.
     */
    private suspend fun ProducerScope<SpotEvent>.spo2(kind: SpotKind): SpotEvent {
        val source = spo2() ?: return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
        if (!spo2Granted()) return SpotEvent.Failed(SpotFailure.PERMISSION_DENIED)
        if (!spo2Claim.take(CLAIM)) return SpotEvent.Failed(SpotFailure.BUSY)
        val worker = HandlerThread("SpotSpo2").apply { start() }
        val handler = Handler(worker.looper)
        val batches = Channel<List<Spo2Reading>>(Channel.UNLIMITED)
        val errored = AtomicReference<SourceFailure?>(null)
        val sink = object : SpotSource.Sink<Spo2Reading> {
            override fun onReadings(readings: List<Spo2Reading>) {
                batches.trySend(readings)
            }

            override fun onError(failure: SourceFailure) {
                errored.compareAndSet(null, failure)
                batches.close()
            }
        }
        val startedAt = System.currentTimeMillis()
        try {
            if (!onHandler(handler) { source.start(handler, sink) }) return SpotEvent.Failed(SpotFailure.FAILED)
            send(SpotEvent.Waiting(offBody = false))
            var moved = false
            val reading = withTimeoutOrNull(limitMillis(kind)) {
                for (batch in batches) {
                    if (batch.any { it.moving }) moved = true
                    // A completed reading from before the start would be one the platform kept.
                    batch.firstOrNull { it.percent != null && it.epochMillis >= startedAt - STALE_SPO2_MILLIS }?.let { return@withTimeoutOrNull it }
                }
                null
            }
            val percent = reading?.percent
            val error = errored.get()
            return when {
                percent != null -> SpotEvent.Result(percent.toDouble())
                error == SourceFailure.NOT_PERMITTED -> SpotEvent.Failed(SpotFailure.NOT_PERMITTED)
                error != null -> SpotEvent.Failed(SpotFailure.FAILED)
                moved -> SpotEvent.Failed(SpotFailure.MOVED)
                else -> SpotEvent.Failed(SpotFailure.NO_SIGNAL)
            }
        } finally {
            handler.post { source.stop() }
            worker.quitSafely()
            spo2Claim.release(CLAIM)
        }
    }

    /**
     * [EcgRecording.RECORD_SECONDS] of unbroken contact from the platform's ECG tracker, its trace
     * sent as it grows, then its heart rate and what its rhythm looks like ([EcgHeartRate]).
     */
    private suspend fun ProducerScope<SpotEvent>.ecg(kind: SpotKind): SpotEvent {
        val source = ecg() ?: return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
        if (!additionalGranted()) return SpotEvent.Failed(SpotFailure.PERMISSION_DENIED)
        val worker = HandlerThread("SpotEcg").apply { start() }
        val handler = Handler(worker.looper)
        val batches = Channel<List<EcgSample>>(Channel.UNLIMITED)
        val errored = AtomicReference<SourceFailure?>(null)
        val sink = sinkOf(batches, errored)
        try {
            if (!onHandler(handler) { source.start(handler, sink) }) return SpotEvent.Failed(SpotFailure.FAILED)
            send(SpotEvent.Progress(0f, SpotHint.TOUCH_ELECTRODES))
            val recording = EcgRecording()
            val complete = withTimeoutOrNull(limitMillis(kind)) {
                var sinceTrace = TRACE_EVERY_SAMPLES
                var shownContact = recording.contact
                for (batch in batches) {
                    for (sample in batch) recording.add(sample.millivolts, sample.touching)
                    sinceTrace += batch.size
                    // The platform can hand over a few points fifty times a second: the screen draws ten times a second.
                    if (sinceTrace >= TRACE_EVERY_SAMPLES || recording.contact != shownContact || recording.isComplete) {
                        send(SpotEvent.Trace(recording.trace(EcgRecording.TRACE_SECONDS), recording.recorded, recording.contact))
                        sinceTrace = 0
                        shownContact = recording.contact
                    }
                    if (recording.isComplete) return@withTimeoutOrNull true
                }
                false
            } == true
            if (!complete) return SpotEvent.Failed(failureOf(errored))
            val samples = recording.samples()
            val result = EcgHeartRate.of(samples)
            debug.event(TAG, "ecg", "beats" to result?.beatCount, "rhythm" to result?.rhythm?.name)
            val trace = EcgTrace(System.currentTimeMillis() - samples.size * MILLIS_PER_SECOND / EcgHeartRate.SAMPLE_RATE_HZ, EcgHeartRate.SAMPLE_RATE_HZ, samples)
            return result?.let { SpotEvent.Result(it.bpm.toDouble(), ecg = it, trace = trace) } ?: SpotEvent.Failed(SpotFailure.NO_SIGNAL)
        } finally {
            handler.post { source.stop() }
            worker.quitSafely()
        }
    }

    /**
     * The platform's body composition for the wearer the phone sent ([profile]), its progress and
     * what the contact lacks sent as they come. A run whose tracker never got its calibration is
     * started again ([BodyCompositionRun]).
     */
    private suspend fun ProducerScope<SpotEvent>.bodyComposition(kind: SpotKind): SpotEvent {
        val wearer = profile() ?: return SpotEvent.Failed(SpotFailure.NO_PROFILE)
        val source = bodyComposition(wearer) ?: return SpotEvent.Failed(SpotFailure.NOT_SUPPORTED)
        if (!additionalGranted()) return SpotEvent.Failed(SpotFailure.PERMISSION_DENIED)
        val worker = HandlerThread("SpotBodyComposition").apply { start() }
        val handler = Handler(worker.looper)
        val batches = Channel<List<BodyCompositionReading>>(Channel.UNLIMITED)
        val errored = AtomicReference<SourceFailure?>(null)
        val sink = sinkOf(batches, errored)
        val run = BodyCompositionRun()
        suspend fun start(): Boolean {
            run.started(System.currentTimeMillis())
            return onHandler(handler) { source.start(handler, sink) }
        }
        try {
            if (!start()) return SpotEvent.Failed(SpotFailure.FAILED)
            send(SpotEvent.Progress(0f))
            var restarts = 0
            val end: SpotEvent? = withTimeoutOrNull(limitMillis(kind)) {
                for (batch in batches) {
                    for (reading in batch) {
                        when (val step = run.next(reading.point)) {
                            BodyCompositionRun.Step.Continue -> Unit
                            is BodyCompositionRun.Step.Progress -> send(SpotEvent.Progress(step.share, step.hint))
                            BodyCompositionRun.Step.Restart -> {
                                restarts++
                                onHandler(handler) { source.stop() }
                                delay(RESTART_DELAY_MILLIS)
                                if (!start()) return@withTimeoutOrNull SpotEvent.Failed(SpotFailure.FAILED)
                                // The rest of this batch is the run given up.
                                break
                            }
                            BodyCompositionRun.Step.Result -> return@withTimeoutOrNull reading.result
                                ?.let { SpotEvent.Result(it.bodyFatPercent, body = it) }
                                ?: SpotEvent.Failed(SpotFailure.FAILED)
                            BodyCompositionRun.Step.NoCalibration -> return@withTimeoutOrNull SpotEvent.Failed(SpotFailure.FAILED)
                        }
                    }
                }
                null
            }
            debug.event(TAG, "body_composition", "restarts" to restarts, "result" to (end is SpotEvent.Result))
            return end ?: SpotEvent.Failed(failureOf(errored))
        } finally {
            handler.post { source.stop() }
            worker.quitSafely()
        }
    }

    /** A sink that hands each batch to [batches], and closes it on the source's error. */
    private fun <T> sinkOf(batches: Channel<List<T>>, errored: AtomicReference<SourceFailure?>) = object : SpotSource.Sink<T> {
        override fun onReadings(readings: List<T>) {
            batches.trySend(readings)
        }

        override fun onError(failure: SourceFailure) {
            errored.compareAndSet(null, failure)
            batches.close()
        }
    }

    /** Why a measurement ended without its reading: the platform's refusal, any other failure of the source, or no signal. */
    private fun failureOf(errored: AtomicReference<SourceFailure?>): SpotFailure = when (errored.get()) {
        SourceFailure.NOT_PERMITTED -> SpotFailure.NOT_PERMITTED
        null -> SpotFailure.NO_SIGNAL
        else -> SpotFailure.FAILED
    }

    /**
     * A heart rate, an HRV or a blood oxygen goes to the entries, measured on the watch, and a body
     * composition as its body fat, lean mass and body water, an ECG to its own series with its trace
     * ([WearLinkEcg]); the air pressure is a reading of the moment, and a pulse-wave window keeps its own row ([PulseWaveSpot]).
     */
    private fun keep(kind: SpotKind, result: SpotEvent.Result) {
        val type = when (kind) {
            SpotKind.HEART_RATE -> WearLinkEntry.Type.HEART_RATE
            SpotKind.HRV -> WearLinkEntry.Type.HRV
            SpotKind.SPO2 -> WearLinkEntry.Type.BLOOD_OXYGEN
            SpotKind.BODY_COMPOSITION -> return keepBody(result.body ?: return)
            SpotKind.ECG -> return keepEcg(result)
            SpotKind.AIR_PRESSURE, SpotKind.PULSE_WAVE -> return
        }
        if (!entries.log(type, result.value, measured = true)) debug.count("spot_unlogged")
    }

    private fun keepEcg(result: SpotEvent.Result) {
        val trace = result.trace ?: return
        val (recording, chunks) = WearLinkEcg.of(trace.startMillis, trace.sampleRateHz, trace.millivolts, result.ecg)
        if (!keepEcg(recording, chunks)) debug.count("spot_ecg_unkept")
    }

    private fun keepBody(body: BodyComposition) {
        val at = System.currentTimeMillis()
        val all = listOf(
            WearLinkEntry.Type.BODY_FAT to body.bodyFatPercent,
            WearLinkEntry.Type.LEAN_BODY_MASS to body.leanMassKg,
            WearLinkEntry.Type.BODY_WATER to body.bodyWaterKg,
        )
        val takes = phoneTakesBodyComposition()
        if (!takes) debug.count("spot_body_composition_withheld")
        for ((type, value) in all.filter { takes || it.first == WearLinkEntry.Type.BODY_FAT }) {
            if (!entries.log(type, value, atMillis = at, measured = true)) debug.count("spot_unlogged")
        }
    }

    private companion object {
        const val TAG = "Spot"
        const val WAKE_LOCK_TAG = "OpenWatch:spot"
        const val MILLIS_PER_SECOND = 1_000L

        /** The spot's name on [SensorClaim]. */
        const val CLAIM = "spot"

        /** A completed SpO2 reading this much older than the start is the platform's last one, not this one. */
        const val STALE_SPO2_MILLIS = 5_000L

        /** A source that hands its result over late, the Samsung platform's, waits up to this after the window. */
        const val RESULT_WAIT_MILLIS = 30_000L

        /** A trace goes to the screen after this many new samples: a tenth of a second. */
        const val TRACE_EVERY_SAMPLES = EcgHeartRate.SAMPLE_RATE_HZ / 10

        /** A body composition tracker given up waits this long before it starts again. */
        const val RESTART_DELAY_MILLIS = 400L

        /** A little past the measurement's own limit, so the lock never ends it early. */
        const val WAKE_LOCK_MARGIN_MILLIS = 10_000L
    }
}
