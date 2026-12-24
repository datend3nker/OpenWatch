package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The links held open to bands, by device id: [HuaweiLinkHub] puts them here, and a sync or a
 * screen that would dial a band uses the held one instead, as a band takes one link at a time.
 *
 * A link is kept with the time its session began, as a band may revoke a session while the
 * link stays up ([grantedLink]); one found revoked is retired, and the hub dials the next at once.
 */
@Singleton
class HuaweiHeldLinks(private val clockMillis: () -> Long) {

    @Inject
    constructor() : this({ System.nanoTime() / NANOS_PER_MILLI })

    private class Held(val link: HuaweiLink, val since: Long) {
        val retired = CompletableDeferred<Unit>()
    }

    private val log = HuaweiLog
    private val links = MutableStateFlow<Map<String, Held>>(emptyMap())
    private val _connected = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    /** Whether each band with a held link has it up, by device id. */
    val connected: StateFlow<Map<String, Boolean>> = _connected.asStateFlow()

    fun linkFor(deviceId: String): HuaweiLink? = links.value[deviceId]?.link?.takeIf { it.isSealed }

    /** The link held to [deviceId] now and each time it changes: null while none is held. */
    fun heldLinks(deviceId: String): Flow<HuaweiLink?> =
        links.map { held -> held[deviceId]?.link?.takeIf { it.isSealed } }.distinctUntilChanged()

    /** How long ago the session of the link held to [deviceId] began, or null with none held. */
    fun ageMillis(deviceId: String): Long? = links.value[deviceId]?.let { clockMillis() - it.since }

    /** Holds [link] to [deviceId], its session just begun. */
    fun put(deviceId: String, link: HuaweiLink) {
        links.update { it + (deviceId to Held(link, clockMillis())) }
        publish()
    }

    fun remove(deviceId: String, link: HuaweiLink) {
        links.update { current -> if (current[deviceId]?.link === link) current - deviceId else current }
        publish()
    }

    /**
     * The link held to [deviceId], with a session the band still grants, or null with none held.
     * A band can revoke a session and keep the link ([HuaweiLink.isRevoked]; a Band 11 did so half
     * a minute in, until its setup was put right, [HuaweiBandSetup]), so a link held longer than
     * [TRUSTED_MILLIS] is asked the band's battery first: one revoked is retired, and the hub's
     * next link, dialled at once, is waited for.
     */
    suspend fun grantedLink(deviceId: String): HuaweiLink? {
        val link = linkFor(deviceId) ?: return null
        if (!link.isRevoked && ((ageMillis(deviceId) ?: 0) < TRUSTED_MILLIS || granted(link))) return link
        log.log("session revoked, dialling again")
        retire(deviceId, link)
        return awaitNext(deviceId, link, RENEW_WAIT_MILLIS)
    }

    /** Asks the band its battery: a revoked session refuses it in plain, which marks the link. */
    private suspend fun granted(link: HuaweiLink): Boolean {
        try {
            HuaweiDeviceConfig(link).battery()
        } catch (_: HuaweiProtocolException) {
            // Refused or unanswered: the link says which.
        }
        return !link.isRevoked
    }

    /** Asks the hub to let [link] go and dial the band again: its session was revoked. */
    fun retire(deviceId: String, link: HuaweiLink) {
        links.value[deviceId]?.takeIf { it.link === link }?.retired?.complete(Unit)
    }

    /** Returns when [link], held to [deviceId], is retired; never for a link not held. */
    suspend fun awaitRetired(deviceId: String, link: HuaweiLink) {
        val held = links.value[deviceId]?.takeIf { it.link === link } ?: awaitCancellation()
        held.retired.await()
    }

    /** The next link held to [deviceId] after [previous], or null when none comes within [timeoutMillis]. */
    suspend fun awaitNext(deviceId: String, previous: HuaweiLink, timeoutMillis: Long): HuaweiLink? =
        withTimeoutOrNull(timeoutMillis) {
            links.map { it[deviceId]?.link }.first { it != null && it !== previous && it.isSealed }
        }

    private fun publish() {
        _connected.value = links.value.mapValues { true }
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L

        /** How long a session is used without asking. */
        const val TRUSTED_MILLIS = 15_000L

        /** How long the hub's next link is waited for: a dial, the handshake and the setup. */
        const val RENEW_WAIT_MILLIS = 20_000L
    }
}
