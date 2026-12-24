package tech.mmarca.openwatch.devices.huawei

import android.os.SystemClock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.LiveReadingKind
import tech.mmarca.openwatch.devices.core.RecordingPhase
import tech.mmarca.openwatch.devices.core.RecordingProgress
import tech.mmarca.openwatch.devices.core.ShownRecording
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * Shows a workout another app records on a band, as Huawei Health shows its own
 * ([HuaweiLinkedWorkout]): over the link held to the band, started once the app first says where
 * its recording stands (an app that says nothing gets nothing on the band), fed the app's figures
 * once a second with the band's heart rate, steps and cadence sent back, paused and resumed with
 * it, and ended when it ends or the app lets go. A link that drops is taken up on the next one
 * held, from the same start. The band keeps the workout as one of its own, which a sync leaves to
 * the app ([HuaweiStore.putLinkedWorkout]).
 */
@Singleton
class HuaweiLinkedWorkoutRunner internal constructor(
    private val held: HuaweiHeldLinks,
    private val store: HuaweiStore,
    private val clockMillis: () -> Long,
    private val uptimeMillis: () -> Long,
) {
    @Inject
    constructor(held: HuaweiHeldLinks, store: HuaweiStore) :
        this(held, store, System::currentTimeMillis, SystemClock::elapsedRealtime)

    private val log = HuaweiLog
    private val _cadence = MutableSharedFlow<Pair<String, LiveReading>>(extraBufferCapacity = CADENCE_BUFFER)

    /**
     * The band's cadence, steps a minute, while it shows another app's workout: what its own
     * figures say each second, by device id. Nothing outside such a workout.
     */
    fun cadence(deviceId: String): Flow<LiveReading> = _cadence.filter { it.first == deviceId }.map { it.second }

    /** Whether [device] can show another app's workout at all. */
    fun can(device: BleSensorDevice): Boolean = HuaweiLinkedWorkout.available(store.capabilities(device.id))

    /** Whether [device] shows another app's workout: it can, and the wearer switched it on (off at first, as a GT 4 did not show one). */
    fun shows(device: BleSensorDevice): Boolean = can(device) && store.showsPhoneWorkout(device.id)

    suspend fun show(device: BleSensorDevice, recording: ShownRecording): Unit = coroutineScope {
        val sport = HuaweiLinkedWorkout.sport(recording.exerciseType)
        if (sport == null || !shows(device)) {
            val why = when {
                sport == null -> "not a run, walk or ride"
                can(device) -> "switched off for the band"
                else -> "the band shows none"
            }
            log.log("linked workout: not shown, $why")
            return@coroutineScope
        }
        val latest = MutableStateFlow<RecordingProgress?>(null)
        val reading = launch(start = CoroutineStart.UNDISPATCHED) { recording.progress.collect { latest.value = it } }
        try {
            // Nothing on the band until the app says where its recording stands.
            if (latest.filterNotNull().first().phase == RecordingPhase.STOPPED) return@coroutineScope
            val ended = CompletableDeferred<Unit>()
            val driving = launch {
                held.heldLinks(device.id).filterNotNull().collectLatest { link ->
                    if (drive(device, link, latest, sport, recording.startedAtMillis / MILLIS)) ended.complete(Unit)
                }
            }
            ended.await()
            driving.cancel()
        } finally {
            reading.cancel()
        }
    }

    /** Shows the workout on [link] until it ends (true) or the link fails (false, for the next one). */
    private suspend fun drive(
        device: BleSensorDevice,
        link: HuaweiLink,
        latest: MutableStateFlow<RecordingProgress?>,
        sport: Int,
        startSecond: Long,
    ): Boolean = coroutineScope {
        val band = BandFigures()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.collect { packet ->
                if (band.take(packet)) band.cadence?.takeIf { it > 0 }?.let { spm ->
                    _cadence.tryEmit(device.id to LiveReading(LiveReadingKind.CADENCE, clockMillis(), spm.toDouble()))
                }
            }
        }
        var started = false
        var ended = false
        try {
            start(link, sport, startSecond)
            started = true
            store.putLinkedWorkout(device.id, startSecond)
            log.log("linked workout: started on the band")
            var phase = RecordingPhase.RUNNING
            while (true) {
                val progress = latest.value ?: break
                if (progress.phase != phase) {
                    change(link, phase, progress.phase, sport, startSecond)
                    phase = progress.phase
                }
                sendFigures(link, progress, band, sport)
                if (phase == RecordingPhase.STOPPED) break
                delay(TICK_MILLIS)
            }
            ended = true
            log.log("linked workout: ended")
            true
        } catch (error: HuaweiProtocolException) {
            log.log("linked workout: link lost: ${error::class.simpleName}")
            false
        } finally {
            listening.cancel()
            // Let go before it ended (the app's session stopped, or the app went): the band is told it ended.
            if (started && !ended) {
                withContext(NonCancellable) {
                    try {
                        end(link, sport, startSecond)
                        log.log("linked workout: ended by the session's end")
                    } catch (_: HuaweiProtocolException) {
                        // The link is gone; the band ends the workout without it.
                    }
                }
            }
        }
    }

    private suspend fun start(link: HuaweiLink, sport: Int, startSecond: Long) {
        // The vendor's app asks first whether a workout runs; no band is asked whether it takes the question, so an answer is not waited for long.
        try {
            link.request(HuaweiLinkedWorkout.WORKOUT, HuaweiLinkedWorkout.STATUS, HuaweiLinkedWorkout.status(), timeout = STATUS_WAIT)
        } catch (_: HuaweiTimeoutException) {
            log.log("linked workout: no answer to the status question")
        } catch (_: HuaweiRefusedException) {
            log.log("linked workout: the status question refused")
        }
        link.request(HuaweiLinkedWorkout.WORKOUT, HuaweiLinkedWorkout.PREPARE, HuaweiLinkedWorkout.prepare())
        link.request(HuaweiLinkedWorkout.WORKOUT, HuaweiLinkedWorkout.LINK, HuaweiLinkedWorkout.link(on = true))
        control(link, HuaweiLinkedWorkout.START, sport, startSecond)
        link.request(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.SWITCH, HuaweiLiveHeartRate.switch(on = true))
    }

    /** From [from] to [to]: a pause, a resume or the end, in the vendor's app's order. */
    private suspend fun change(link: HuaweiLink, from: RecordingPhase, to: RecordingPhase, sport: Int, startSecond: Long) {
        when (to) {
            RecordingPhase.PAUSED -> {
                link.request(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.SWITCH, HuaweiLiveHeartRate.switch(on = false))
                control(link, HuaweiLinkedWorkout.PAUSE, sport, startSecond)
                link.request(HuaweiLinkedWorkout.WORKOUT, HuaweiLinkedWorkout.LINK, HuaweiLinkedWorkout.link(on = false))
            }
            RecordingPhase.RUNNING -> if (from == RecordingPhase.PAUSED) {
                link.request(HuaweiLinkedWorkout.WORKOUT, HuaweiLinkedWorkout.LINK, HuaweiLinkedWorkout.link(on = true))
                control(link, HuaweiLinkedWorkout.RESUME, sport, startSecond)
                link.request(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.SWITCH, HuaweiLiveHeartRate.switch(on = true))
            }
            RecordingPhase.STOPPED -> end(link, sport, startSecond)
        }
    }

    private suspend fun end(link: HuaweiLink, sport: Int, startSecond: Long) {
        control(link, HuaweiLinkedWorkout.STOP, sport, startSecond)
        link.request(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.SWITCH, HuaweiLiveHeartRate.switch(on = false))
        link.request(HuaweiLinkedWorkout.WORKOUT, HuaweiLinkedWorkout.LINK, HuaweiLinkedWorkout.link(on = false))
    }

    private suspend fun control(link: HuaweiLink, operation: Int, sport: Int, startSecond: Long) {
        link.request(HuaweiLinkedWorkout.WORKOUT, HuaweiLinkedWorkout.CONTROL, HuaweiLinkedWorkout.control(operation, sport, clockMillis() / MILLIS, startSecond))
    }

    /** The app's figures of now, the time carried on from its last word while it runs, with the band's own. */
    private suspend fun sendFigures(link: HuaweiLink, progress: RecordingProgress, band: BandFigures, sport: Int) {
        val now = clockMillis()
        val elapsed = if (progress.phase == RecordingPhase.RUNNING) {
            progress.elapsedSeconds + ((now - progress.atMillis).coerceIn(0, STALE_MILLIS) / MILLIS)
        } else {
            progress.elapsedSeconds
        }
        val figures = HuaweiLinkedFigures(
            phase = when (progress.phase) {
                RecordingPhase.RUNNING -> HuaweiLinkedPhase.RUNNING
                RecordingPhase.PAUSED -> HuaweiLinkedPhase.PAUSED
                RecordingPhase.STOPPED -> HuaweiLinkedPhase.STOPPED
            },
            elapsedSeconds = elapsed,
            distanceMetres = progress.distanceMetres,
            speedMetresPerSecond = progress.speedMetresPerSecond,
            averageSpeedMetresPerSecond = progress.averageSpeedMetresPerSecond,
            maxSpeedMetresPerSecond = progress.maxSpeedMetresPerSecond,
            activeKcal = progress.activeKcal,
            totalKcal = progress.totalKcal,
            ascentMetres = progress.ascentMetres,
            descentMetres = progress.descentMetres,
            heartRateBpm = band.heartRate,
            steps = band.steps,
            cadence = band.cadence,
        )
        link.send(HuaweiDataSync.SERVICE, HuaweiLinkedWorkout.DATA, HuaweiLinkedWorkout.figures(figures, sport, now / MILLIS))
        link.send(HuaweiDataSync.SERVICE, HuaweiLinkedWorkout.DATA, HuaweiLinkedWorkout.posture(uptimeMillis()))
    }

    /** What the band said of itself lately: its heart rate (its stream's, else its figures'), steps and cadence. */
    private class BandFigures {
        @Volatile var heartRate: Int? = null
        @Volatile var steps: Long? = null
        @Volatile var cadence: Int? = null

        /** Takes what [packet] says of the band; true when it was the band's figures of a second. */
        fun take(packet: HuaweiPacket): Boolean {
            try {
                when {
                    packet.isOf(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.READINGS) ->
                        HuaweiLiveHeartRate.readings(packet.tlv()).lastOrNull()?.let { heartRate = it.bpm }
                    packet.isOf(HuaweiDataSync.SERVICE, HuaweiLinkedWorkout.DATA) ->
                        HuaweiLinkedWorkout.bandFigures(packet.tlv())?.let { figures ->
                            HuaweiLinkedWorkout.bandHeartRate(figures)?.let { heartRate = it }
                            HuaweiLinkedWorkout.bandSteps(figures)?.let { steps = it }
                            HuaweiLinkedWorkout.bandCadence(figures)?.let { cadence = it }
                            return true
                        }
                }
            } catch (_: HuaweiProtocolException) {
                // One unreadable message: the figures before it stand.
            }
            return false
        }
    }

    private companion object {
        const val MILLIS = 1_000L
        const val TICK_MILLIS = 1_000L
        const val CADENCE_BUFFER = 8

        val STATUS_WAIT = 2.seconds

        /** How long the app's time is carried on without a word from it: then it stands still. */
        const val STALE_MILLIS = 10_000L
    }
}
