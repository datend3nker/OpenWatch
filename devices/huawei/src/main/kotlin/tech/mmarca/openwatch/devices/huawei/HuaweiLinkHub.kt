package tech.mmarca.openwatch.devices.huawei

import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.pairing.CompanionPresenceObserver
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * Holds a link open to each band that is added and switched on, as the vendor's app does: the
 * band sends what it has of its own accord (its battery, its finding the phone, its music
 * buttons, its weather request), and is told the phone's notifications. A sync uses the held
 * link instead of dialling ([HuaweiSessions.open]).
 *
 * A link that drops is dialled again after a pause that grows while dials fail (30 seconds to
 * 5 minutes), or at once when Android says the band is near; one retired because the band
 * revoked its session ([HuaweiHeldLinks.grantedLink]) is dialled again at once. The radio is given
 * up whenever another part of the app asks for it, and taken again after. A band that refused
 * its key is not dialled until it is added again.
 */
@Singleton
class HuaweiLinkHub @Inject constructor(
    private val registry: DeviceRegistry,
    private val store: HuaweiStore,
    private val sessions: HuaweiSessions,
    private val held: HuaweiHeldLinks,
    private val responder: HuaweiBandResponder,
    private val checkIn: HuaweiBandCheckIn,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
) : CompanionPresenceObserver {

    private val log = HuaweiLog
    private val holders = HashMap<String, Job>()
    private val near = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Follows the registry: a band added or switched on is held, one removed or switched off let go. */
    fun start() {
        scope.launch(dispatchers.io) {
            registry.devicesFlow.collect { devices -> follow(devices) }
        }
    }

    override fun onCompanionDeviceAppeared(address: String) {
        near.tryEmit(address.uppercase())
    }

    @Synchronized
    private fun follow(devices: List<BleSensorDevice>) {
        val wanted = devices.filter { it.integration == HuaweiWatches.INTEGRATION && it.enabled }.associateBy { it.id }
        for (id in holders.keys - wanted.keys) holders.remove(id)?.cancel()
        for ((id, device) in wanted) {
            if (holders[id]?.isActive == true) continue
            holders[id] = scope.launch(dispatchers.io) { holdWhileWanted(device) }
        }
    }

    private suspend fun holdWhileWanted(device: BleSensorDevice) {
        var pause = MIN_PAUSE
        while (true) {
            if (store.isRefused(device.id) || store.key(device.id) == null) return
            val began = Instant.now()
            var retired = false
            var ran = false
            var yielded = false
            try {
                val outcome = sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                    // First, while the session is new: the band's clock, its battery, what it is.
                    checkIn.run(device, link)
                    held.put(device.id, link)
                    ran = true
                    log.log("link held")
                    try {
                        servedUntilRetired(device, link)
                    } finally {
                        held.remove(device.id, link)
                    }
                }
                retired = outcome == true
                // The session ran, then gave up the radio to another task (not a band-side drop, not busy at the start).
                yielded = outcome == null && ran
                // Why the held session ended, so a shared capture tells a band-side drop from the radio taken elsewhere.
                log.log("held link ended: ${endReason(outcome)}")
            } catch (error: CancellationException) {
                throw error
            } catch (_: HuaweiNotPairedException) {
                return
            } catch (error: Exception) {
                log.log("link not held: ${error::class.simpleName}")
            }
            if (retired) continue
            // A session that ran and then yielded the radio to another part of the app is healthy —
            // the band is there — so dial again soon, as a persistent companion would, rather than
            // on the failed-dial backoff, which is for a band out of reach. A link that lasted is
            // dialled again soon too; dials that keep failing, less and less often.
            val soon = yielded || Duration.between(began, Instant.now()) > LASTED
            val wait = if (soon) MIN_PAUSE else pause
            pause = if (soon) MIN_PAUSE else minOf(pause.multipliedBy(2), MAX_PAUSE)
            val address = device.address.uppercase()
            withTimeoutOrNull(wait.toMillis()) { near.first { it == address } }
        }
    }

    /**
     * Why [outcome] of [HuaweiSessions.hold] ended a held session: the band dropped the link
     * (false), the band revoked the session so the hub dials again (true), or the radio was busy
     * or asked for by another part of the app (null). Structure only, for a wearer's shared capture.
     */
    private fun endReason(outcome: Boolean?): String = when (outcome) {
        false -> "the band dropped the link"
        true -> "the session was retired, dialling again"
        null -> "the radio was busy or taken by another task"
    }

    /** Serves [link] until it drops (false) or is retired (true). */
    private suspend fun servedUntilRetired(device: BleSensorDevice, link: HuaweiLink): Boolean = coroutineScope {
        val serving = async { responder.serve(device, link); false }
        val retiring = async { held.awaitRetired(device.id, link); true }
        select { serving.onAwait { it }; retiring.onAwait { it } }.also {
            serving.cancel()
            retiring.cancel()
        }
    }

    private companion object {
        val MIN_PAUSE: Duration = Duration.ofSeconds(30)
        val MAX_PAUSE: Duration = Duration.ofMinutes(5)
        val LASTED: Duration = Duration.ofMinutes(1)
    }
}
