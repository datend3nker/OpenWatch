package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** A band that has no key kept, or that refused the one kept: it must be added again. */
class HuaweiNotPairedException(cause: Throwable? = null) : HuaweiProtocolException("the band must be paired again", cause)

/** The band refused the kept key, not yet often enough to take the pairing as lost: worth another try. */
class HuaweiKeyRefusedException(cause: Throwable? = null) : HuaweiProtocolException("the band refused the kept key, for now", cause)

/**
 * Opens sessions with a band: the link, the handshake with what the phone keeps for it, and
 * the body run on the sealed link. Each message's direction, command and size go to
 * [HuaweiLog], never a value.
 */
@Singleton
class HuaweiSessions @Inject constructor(
    private val radio: HuaweiRadio,
    private val store: HuaweiStore,
    private val held: HuaweiHeldLinks,
) {
    private val log = HuaweiLog

    /**
     * A session with a registered band, under the key its pairing left: the link held open to it
     * when there is one still granted ([HuaweiHeldLinks.grantedLink]), a link of its own otherwise. A band that
     * refuses the key is marked so.
     */
    suspend fun <T> open(device: BleSensorDevice, owner: String, body: suspend (HuaweiLink) -> T): T {
        held.grantedLink(device.id)?.let { return body(it) }
        val (identity, key) = credentials(device)
        return radio.withTransport(device.address, store.isClassic(device.id), owner) { transport ->
            transport.withHuaweiLink(log::log) { link ->
                handshake(device, link, identity, key)
                answeringCloud(link) {
                    settle(device, link)
                    body(link)
                }
            }
        }
    }

    /**
     * Holds a session with a registered band open for [body], which lasts as long as it likes;
     * the radio is given up as soon as another part of the app asks for it. [answer] answers
     * what the band asks of its own accord, from the moment the session is sealed: the band asks
     * during the setup too, and asks in vain if no one listens yet. Null when the radio was busy,
     * or was asked for.
     */
    suspend fun <T> hold(
        device: BleSensorDevice,
        answer: suspend (HuaweiLink) -> Unit = {},
        body: suspend (HuaweiLink) -> T,
    ): T? {
        val (identity, key) = credentials(device)
        return radio.withHeldTransport(device.address, store.isClassic(device.id), RadioLeaseOwner.NOTIFICATIONS) { transport ->
            transport.withHuaweiLink(log::log) { link ->
                handshake(device, link, identity, key)
                answeringCloud(link) {
                    coroutineScope {
                        val answering = launch { answer(link) }
                        try {
                            settle(device, link)
                            body(link)
                        } finally {
                            answering.cancel()
                        }
                    }
                }
            }
        }
    }

    /**
     * Runs [body] while the band's requests to the vendor's cloud are answered on the phone
     * ([HuaweiHttpProxy]), as the vendor's app answers them, on every session and from its start.
     */
    private suspend fun <T> answeringCloud(link: HuaweiLink, body: suspend () -> T): T = coroutineScope {
        val answering = launch {
            link.unsolicited.collect { packet ->
                val request = HuaweiHttpProxy.request(packet) ?: return@collect
                try {
                    link.send(HuaweiDataSync.SERVICE, HuaweiHttpProxy.COMMAND, HuaweiHttpProxy.answer(request))
                    log.log("cloud request answered on the phone")
                } catch (error: HuaweiProtocolException) {
                    log.log("cloud request not answered: ${error::class.simpleName}")
                }
            }
        }
        try {
            body()
        } finally {
            answering.cancel()
        }
    }

    /** Tells the band, as the vendor's app does at every connection, that it is set up with this phone, under the account named for it. */
    private suspend fun settle(device: BleSensorDevice, link: HuaweiLink) {
        HuaweiBandSetup(link, store.capabilities(device.id), log::log)
            .complete(device.bluetoothName ?: device.displayName, System.currentTimeMillis(), store.account(device.id))
    }

    private fun credentials(device: BleSensorDevice): Pair<HuaweiIdentity, ByteArray> {
        val identity = store.identity(device.id)
        val key = store.key(device.id)
        if (identity == null || key == null) throw HuaweiNotPairedException()
        return identity to key
    }

    private suspend fun handshake(device: BleSensorDevice, link: HuaweiLink, identity: HuaweiIdentity, key: ByteArray) {
        try {
            HuaweiHandshake(link, identity, device.address, storedKey = key, mayPair = false).run()
        } catch (lost: HuaweiPairingLostException) {
            // A band can refuse a good key for a while (a Watch Fit 4 did, after a night out of reach,
            // and took the same key minutes later): the pairing is taken as lost only at the third refusal in a row.
            val refusals = store.keyRefusals(device.id) + 1
            store.putKeyRefusals(device.id, refusals)
            if (refusals < REFUSALS_BEFORE_LOST) {
                log.log("the band refused the kept key ($refusals of $REFUSALS_BEFORE_LOST): tried again at the next dial")
                throw HuaweiKeyRefusedException(lost)
            }
            log.log("the band refused the kept key $refusals times in a row")
            store.putRefused(device.id, true)
            throw HuaweiNotPairedException(lost)
        }
        if (store.keyRefusals(device.id) > 0) store.putKeyRefusals(device.id, 0)
        if (store.isRefused(device.id)) store.putRefused(device.id, false)
    }

    /** Pairs with the band at [address] as [identity], and runs [body] on the session it opens. */
    suspend fun <T> pair(
        address: String,
        classic: Boolean,
        identity: HuaweiIdentity,
        owner: String,
        onStep: (HuaweiHandshakeStep) -> Unit,
        body: suspend (HuaweiLink, HuaweiSessionStart) -> T,
    ): T = radio.withTransport(address, classic, owner) { transport ->
        transport.withHuaweiLink(log::log) { link ->
            val start = HuaweiHandshake(link, identity, address, storedKey = null, mayPair = true, onStep = onStep).run()
            log.log("paired by handshake ${start.params.deviceSupportType}")
            answeringCloud(link) { body(link, start) }
        }
    }

    private companion object {
        /** Refusals of the kept key in a row before the pairing is taken as lost. */
        const val REFUSALS_BEFORE_LOST = 3
    }
}
