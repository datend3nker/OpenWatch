package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The band's quick replies ([HuaweiQuickReplies]): the wearer's list, or the app's own in the
 * phone's language until they set one, sent at each link and at once when they change it. The
 * replies' text never reaches the log, only their count.
 */
@Singleton
class HuaweiQuickRepliesRelay @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: HuaweiStore,
    private val held: HuaweiHeldLinks,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
) : HuaweiBandListener {

    private val log = HuaweiLog

    override fun handles(packet: HuaweiPacket): Boolean = false

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) = Unit

    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        tell(device.id, link)
    }

    /** Whether the band takes a list from the phone. */
    fun available(deviceId: String): Boolean = HuaweiQuickReplies.available(store.capabilities(deviceId))

    /** The list as the settings screen shows it: one a line. */
    fun text(deviceId: String): String = replies(deviceId).joinToString("\n")

    /** Keeps the list in [text] and sends it over the held link; false where none is held, and it goes at the next. */
    suspend fun save(deviceId: String, text: String): Boolean {
        store.putQuickReplies(deviceId, HuaweiQuickReplies.replies(text))
        val link = held.grantedLink(deviceId) ?: return false
        scope.launch(dispatchers.io) { runCatching { tell(deviceId, link) }.onFailure { log.log("quick replies not sent: ${it::class.simpleName}") } }
        return true
    }

    private suspend fun tell(deviceId: String, link: HuaweiLink) {
        if (!available(deviceId)) return
        val replies = replies(deviceId)
        if (replies.isEmpty()) return
        val p2p = HuaweiP2P(link)
        with(HuaweiQuickReplies) {
            // The connect clears the band's list; its answer says it is ready for the new one.
            p2p.request(MODULE, BAND_APP, LOCAL_FINGERPRINT, BAND_FINGERPRINT, connect()) ?: return log.log("quick replies: the band's home app did not answer")
            p2p.send(MODULE, BAND_APP, LOCAL_FINGERPRINT, BAND_FINGERPRINT, update(replies))
        }
        log.log("quick replies: ${replies.size} sent")
    }

    private fun replies(deviceId: String): List<String> =
        store.quickReplies(deviceId) ?: HuaweiQuickReplies.replies(context.getString(R.string.huawei_quick_replies_default))
}
