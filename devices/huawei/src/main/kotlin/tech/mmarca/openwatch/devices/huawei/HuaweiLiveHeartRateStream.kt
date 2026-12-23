package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.LiveReadingKind

/**
 * A band's heart rate as it measures it, while collected: on each link held to it the stream is
 * switched on ([HuaweiLiveHeartRate]), its readings passed on, and switched off when collecting
 * stops. A link that drops ends its stream, and the next one held starts it again. Nothing is
 * dialled for it: the band streams over the link the app holds anyway.
 */
@Singleton
class HuaweiLiveHeartRateStream @Inject constructor(private val held: HuaweiHeldLinks) {

    private val log = HuaweiLog

    @OptIn(ExperimentalCoroutinesApi::class)
    fun readings(deviceId: String): Flow<LiveReading> =
        held.heldLinks(deviceId).flatMapLatest { link -> if (link == null) emptyFlow() else stream(link) }

    private fun stream(link: HuaweiLink): Flow<LiveReading> = channelFlow {
        // Listening before the switch, so the first reading is not missed.
        launch(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.filter { it.isOf(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.READINGS) }.collect { packet ->
                val readings = try {
                    HuaweiLiveHeartRate.readings(packet.tlv())
                } catch (_: HuaweiProtocolException) {
                    emptyList()
                }
                for (reading in readings) send(LiveReading(LiveReadingKind.HEART_RATE, reading.epochSecond * MILLIS, reading.bpm.toDouble()))
            }
        }
        try {
            link.request(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.SWITCH, HuaweiLiveHeartRate.switch(on = true))
            log.log("live heart rate: on")
        } catch (error: HuaweiProtocolException) {
            log.log("live heart rate: not switched on: ${error::class.simpleName}")
            return@channelFlow
        }
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) {
                try {
                    link.send(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.SWITCH, HuaweiLiveHeartRate.switch(on = false))
                    log.log("live heart rate: off")
                } catch (_: HuaweiProtocolException) {
                    // The link is gone, and the stream with it.
                }
            }
        }
    }

    private companion object {
        const val MILLIS = 1_000L
    }
}
