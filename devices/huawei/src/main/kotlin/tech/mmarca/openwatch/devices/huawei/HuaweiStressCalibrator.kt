package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner

/** How a stress calibration ended. */
sealed interface HuaweiStressOutcome {
    /** The band now measures stress on its own, from this first score and its level (1 relaxed to 4 high). */
    data class Calibrated(val score: Int, val level: Int) : HuaweiStressOutcome

    /** The same, kept for the band's next link: its link dropped after the measurement. */
    data class Kept(val score: Int, val level: Int) : HuaweiStressOutcome

    /** The band's beats were too few or too unsteady: it sat loose, or the wearer moved. */
    data object Unsteady : HuaweiStressOutcome

    /** The band could not be reached, or its link dropped during the measurement. */
    data object Unreachable : HuaweiStressOutcome
}

/**
 * Calibrates a band's stress measuring, as the vendor's app does before it switches it on: the
 * band runs its rhythm test for a minute and sends each heartbeat, the phone works a first
 * stress score out of them with the figures behind it ([HuaweiStress.calibration]), and the band
 * is sent both and measures on its own from then on ([HuaweiSettingsService.saveStressCalibration]).
 * Nothing of the measurement is kept but that calibration, with the band's own state.
 */
@Singleton
class HuaweiStressCalibrator internal constructor(
    private val registry: DeviceRegistry,
    private val sessions: HuaweiSessions,
    private val settings: HuaweiSettingsService,
    private val clockMillis: () -> Long,
) {
    @Inject
    constructor(registry: DeviceRegistry, sessions: HuaweiSessions, settings: HuaweiSettingsService) :
        this(registry, sessions, settings, System::currentTimeMillis)

    private val log = HuaweiLog

    /**
     * Measures for [MEASURE_SECONDS] on the band [deviceId], telling [onSecondsLeft] each second,
     * and switches its stress measuring on from what came. Cancelled, it stops the band's test.
     */
    suspend fun calibrate(deviceId: String, onSecondsLeft: (Int) -> Unit): HuaweiStressOutcome {
        val device = registry.devices.firstOrNull { it.id == deviceId } ?: return HuaweiStressOutcome.Unreachable
        val measured = try {
            sessions.open(device, RadioLeaseOwner.SETTINGS) { link -> measure(link, onSecondsLeft) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log.log("stress calibration: band not reached: ${error::class.simpleName}")
            return HuaweiStressOutcome.Unreachable
        }
        log.log("stress calibration: ${measured.beats.size} beat(s) in ${measured.seconds} s")
        val calibration = HuaweiStress.calibration(measured.beats, measured.seconds, clockMillis() / MILLIS)
            ?: return HuaweiStressOutcome.Unsteady
        val level = HuaweiStressScore.level(calibration.score)
        val sent = try {
            settings.saveStressCalibration(deviceId, calibration)
        } catch (error: HuaweiProtocolException) {
            log.log("stress calibration: not sent: ${error::class.simpleName}")
            false
        }
        return if (sent) HuaweiStressOutcome.Calibrated(calibration.score, level) else HuaweiStressOutcome.Kept(calibration.score, level)
    }

    private class Measured(val beats: List<HuaweiBeat>, val seconds: Int)

    private suspend fun measure(link: HuaweiLink, onSecondsLeft: (Int) -> Unit): Measured = coroutineScope {
        val beats = ArrayList<HuaweiBeat>()
        // Listening before the test starts, so its first beats are not missed.
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.filter { it.isOf(HuaweiStress.RHYTHM_SERVICE, HuaweiStress.RHYTHM_BEATS) }.collect { packet ->
                try {
                    beats += HuaweiStress.beats(packet.tlv())
                } catch (_: HuaweiProtocolException) {
                    // One unreadable message is a few beats fewer.
                }
            }
        }
        // A link that drops ends the measurement at once.
        val lost = launch(start = CoroutineStart.UNDISPATCHED) { throw link.awaitLost() }
        val started = clockMillis()
        try {
            link.send(HuaweiStress.RHYTHM_SERVICE, HuaweiStress.RHYTHM_SWITCH, HuaweiStress.rhythmTest(start = true))
            for (left in MEASURE_SECONDS downTo 1) {
                onSecondsLeft(left)
                delay(MILLIS)
            }
            onSecondsLeft(0)
        } finally {
            withContext(NonCancellable) {
                lost.cancel()
                listening.cancelAndJoin()
                try {
                    link.send(HuaweiStress.RHYTHM_SERVICE, HuaweiStress.RHYTHM_SWITCH, HuaweiStress.rhythmTest(start = false))
                } catch (_: HuaweiProtocolException) {
                    // The link is gone, and the band's test with it.
                }
            }
        }
        Measured(beats, ((clockMillis() - started) / MILLIS).toInt())
    }

    private companion object {
        /** As long as the vendor's app measures; the figures take 51 to 69 seconds of beats. */
        const val MEASURE_SECONDS = 60
        const val MILLIS = 1000L
    }
}
