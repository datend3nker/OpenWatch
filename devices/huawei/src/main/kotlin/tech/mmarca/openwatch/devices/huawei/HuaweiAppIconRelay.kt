package tech.mmarca.openwatch.devices.huawei

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.Channel
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The icons of the apps whose notifications go to a band ([HuaweiAppIcons]): an app is offered
 * once a link, after its first notification on it, and the band takes the sizes it lacks. One app
 * at a time, while the link is held. Neither an app's name nor its package reaches the log.
 */
@Singleton
class HuaweiAppIconRelay @Inject constructor(
    private val store: HuaweiStore,
    private val source: HuaweiAppIconSource,
) : HuaweiBandListener {

    private val log = HuaweiLog

    /** The apps waiting on each held band's link, and those offered on it. */
    private class Offers(val waiting: Channel<String>, val offered: MutableSet<String> = ConcurrentHashMap.newKeySet())

    private val offers = ConcurrentHashMap<String, Offers>()

    override fun handles(packet: HuaweiPacket): Boolean = false

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) = Unit

    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        if (!HuaweiAppIcons.available(store.capabilities(device.id))) return
        val mine = Offers(Channel(Channel.UNLIMITED))
        offers[device.id] = mine
        try {
            val p2p = HuaweiP2P(link)
            for (packageName in mine.waiting) {
                try {
                    offer(link, p2p, packageName)
                } catch (error: HuaweiProtocolException) {
                    if (link.isRevoked || error is HuaweiLinkLostException) throw error
                    log.log("app icon not sent: ${error::class.simpleName}")
                }
            }
        } finally {
            offers.remove(device.id, mine)
            mine.waiting.close()
        }
    }

    /** Has [packageName]'s icon offered to the band [deviceId], unless it was on this link already. */
    fun notified(deviceId: String, packageName: String) {
        val mine = offers[deviceId] ?: return
        if (mine.offered.add(packageName)) mine.waiting.trySend(packageName)
    }

    private suspend fun offer(link: HuaweiLink, p2p: HuaweiP2P, packageName: String) {
        val (label, version) = source.app(packageName) ?: return
        val hash = HuaweiAppIcons.hash(packageName, version)
        val talk = { data: ByteArray -> HuaweiAppIconTalk(p2p, data) }
        var answer = talk(HuaweiAppIcons.offer(packageName, label, hash)).send()
        var sizes = 0
        // The band asks for three sizes at most; a band that asks on and on is stopped.
        repeat(MAX_ASKS) {
            val ask = answer?.let(HuaweiAppIcons::ask) ?: return log.log("app icon: the band's icon app did not answer")
            if (ask.done) return log.log("app icon: $sizes sizes sent, the band has it")
            if (!ask.wantsSize) return talk(HuaweiAppIcons.answer(packageName, hash, HuaweiAppIcons.NO_SIZE)).tell()
            val pixels = source.pixels(packageName, ask.width, ask.height)
                ?: return talk(HuaweiAppIcons.answer(packageName, hash, HuaweiAppIcons.NO_ICON)).tell()
            HuaweiFileUpload(link).upload(HuaweiAppIcons.file(packageName, hash, ask.code, HuaweiAppIcons.encode(ask.width, ask.height, pixels)))
            sizes++
            answer = talk(HuaweiAppIcons.sent(packageName, hash, ask.code)).send()
        }
        log.log("app icon: stopped after $sizes sizes")
    }

    private companion object {
        const val MAX_ASKS = 5
    }
}

/** One message to the band's icon app: [send] waits for its answer, [tell] for nothing. */
private class HuaweiAppIconTalk(private val p2p: HuaweiP2P, private val data: ByteArray) {
    suspend fun send(): ByteArray? =
        p2p.request(HuaweiAppIcons.MODULE, HuaweiAppIcons.BAND_APP, HuaweiAppIcons.LOCAL_FINGERPRINT, HuaweiAppIcons.BAND_FINGERPRINT, data)

    suspend fun tell() = p2p.send(HuaweiAppIcons.MODULE, HuaweiAppIcons.BAND_APP, HuaweiAppIcons.LOCAL_FINGERPRINT, HuaweiAppIcons.BAND_FINGERPRINT, data)
}
