package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * Finds a band from the phone: has it alert over the held link (or a link of its own), until the
 * phone stops it, the wearer stops it on the band, or [ALERT_MILLIS] pass; then stops it.
 */
@Singleton
class HuaweiBandFinder @Inject constructor(
    private val sessions: HuaweiSessions,
    private val store: HuaweiStore,
) {
    private val log = HuaweiLog

    /** Whether the band said, at its last session, that it can be found this way. */
    fun available(deviceId: String): Boolean = HuaweiFindBand.available(store.capabilities(deviceId))

    /**
     * Has the band alert until [stop] completes, and returns whether it could be told: false
     * where it has no such alert or could not be reached. A cancelled find still stops the alert.
     */
    suspend fun find(device: BleSensorDevice, stop: Deferred<Unit>): Boolean {
        if (!available(device.id)) return false
        return try {
            sessions.open(device, RadioLeaseOwner.FIND) { link -> alertUntilStopped(link, stop) }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log.log("band not found: ${error::class.simpleName}")
            false
        }
    }

    private suspend fun alertUntilStopped(link: HuaweiLink, stop: Deferred<Unit>) = coroutineScope {
        // Listening before the alert starts, so an answer that comes at once is not missed.
        val stoppedOnBand = async(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.first { packet ->
                packet.isOf(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG) && HuaweiFindBand.bandSays(packet.tlv())
                    .also { action -> if (action != null) log.log("find: the band says $action") } == STOPPED_ON_BAND
            }
        }
        try {
            link.send(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG, HuaweiFindBand.alert(on = true))
            withTimeoutOrNull(ALERT_MILLIS) {
                select {
                    stop.onAwait {}
                    stoppedOnBand.onAwait {}
                }
            }
        } finally {
            stoppedOnBand.cancel()
            withContext(NonCancellable) {
                runCatching { link.send(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG, HuaweiFindBand.alert(on = false)) }
            }
        }
    }

    private companion object {
        const val ALERT_MILLIS = 60_000L

        /** What the band's find-device app sends when the wearer stops the alert. */
        const val STOPPED_ON_BAND = 4
    }
}
