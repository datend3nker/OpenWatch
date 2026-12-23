package tech.mmarca.openwatch.devices.huawei

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.data.repository.WatchNotificationPrefsStore
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.notifications.NotificationActionRole
import tech.mmarca.openwatch.devices.notifications.NotificationActions
import tech.mmarca.openwatch.devices.notifications.NotificationFilter
import tech.mmarca.openwatch.devices.notifications.NotificationMsg
import tech.mmarca.openwatch.devices.notifications.NotificationSink
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The phone's notifications on the bands, over the link held open to each: posted as they come
 * (a call as a call, with its buttons; a message, a mail or any other with its title, sender and
 * text), taken off when the phone takes them off, and what the wearer does on the band carried
 * out on the phone: a call answered or declined, a reply sent. Which apps send is the shared
 * choice ([WatchNotificationPrefsStore]); each band has its own switch ([HuaweiStore]). The
 * app's icon follows its first notification on a link ([HuaweiAppIconRelay]).
 */
@Singleton
class HuaweiNotificationRelay @Inject constructor(
    private val settings: WatchNotificationPrefsStore,
    private val registry: DeviceRegistry,
    private val store: HuaweiStore,
    private val held: HuaweiHeldLinks,
    private val actions: NotificationActions,
    private val icons: HuaweiAppIconRelay,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
) : NotificationSink, HuaweiBandListener {

    private val log = HuaweiLog
    private var messageId = 0

    /** What each band was last sent, by its key: a removal and a reply name it so. */
    private val sent = ConcurrentHashMap<String, NotificationMsg>()

    /** The band's terms, asked once a link. */
    private val terms = ConcurrentHashMap<HuaweiLink, HuaweiNotificationTerms>()

    override fun hasTarget(): Boolean = settings.enabled && targets().isNotEmpty()

    override fun onNotification(message: NotificationMsg) {
        if (!settings.enabled || !settings.sends(message.packageName)) return
        val bands = targets()
        if (bands.isEmpty()) return
        scope.launch(dispatchers.io) {
            for (device in bands) {
                val link = held.grantedLink(device.id) ?: continue
                runSuspendCatching { deliver(device, link, message) }
                    .onFailure { log.log("notification not delivered: ${it::class.simpleName}") }
            }
        }
    }

    private suspend fun deliver(device: BleSensorDevice, link: HuaweiLink, message: NotificationMsg) {
        val notifications = HuaweiNotifications(link, store.capabilities(device.id))
        val key = message.id.toString()
        if (message.removed) {
            val earlier = sent.remove(key) ?: return
            if (earlier.categoryOrdinal == NotificationFilter.Category.INCOMING_CALL) {
                notifications.send(stopCall(earlier), terms[link] ?: HuaweiNotificationTerms.DEFAULT)
                log.log("call: the band told it ended")
            } else {
                notifications.remove(toBand(earlier))
            }
            return
        }
        val bandTerms = terms.getOrPut(link) { notifications.terms() }
        sent[key] = message
        notifications.send(toBand(message), bandTerms)
        // The app's icon goes after its first notification on the link, so a ringing call waits on nothing.
        if (message.categoryOrdinal != NotificationFilter.Category.INCOMING_CALL) icons.notified(device.id, message.packageName)
    }

    /** The bands a notification goes to: each with a link held, which is made sure of before sending ([HuaweiHeldLinks.grantedLink]). */
    private fun targets(): List<BleSensorDevice> =
        registry.devices.filter {
            it.integration == HuaweiWatches.INTEGRATION && it.enabled && store.showsNotifications(it.id) && held.linkFor(it.id) != null
        }

    @Synchronized
    private fun nextMessageId(): Int {
        messageId = (messageId + 1) and 0xFF
        return messageId
    }

    private fun toBand(message: NotificationMsg): HuaweiNotification {
        val call = message.categoryOrdinal == NotificationFilter.Category.INCOMING_CALL
        return HuaweiNotification(
            messageId = nextMessageId(),
            type = when {
                call -> HuaweiNotificationType.CALL
                message.categoryOrdinal == NotificationFilter.Category.MISSED_CALL -> HuaweiNotificationType.MISSED_CALL
                message.categoryOrdinal == NotificationFilter.Category.SMS -> HuaweiNotificationType.SMS
                message.categoryOrdinal == NotificationFilter.Category.EMAIL -> HuaweiNotificationType.EMAIL
                else -> HuaweiNotificationType.GENERIC
            },
            title = message.title ?: message.appLabel,
            sender = if (call) message.title else message.subtitle ?: message.appLabel,
            text = message.body,
            packageName = message.packageName,
            key = message.id.toString(),
            notificationId = (message.id and Int.MAX_VALUE.toLong()).toInt(),
            replyable = message.actions.any { it.isReply && it.fireableFromBackground },
            number = if (call) message.body else null,
        )
    }

    private fun stopCall(call: NotificationMsg) = toBand(call).let {
        HuaweiNotification(it.messageId, HuaweiNotificationType.STOP_CALL, null, null, null, null, it.key, it.notificationId, replyable = false)
    }

    override fun handles(packet: HuaweiPacket): Boolean =
        packet.isOf(HuaweiNotifications.SERVICE, HuaweiNotifications.REPLY) ||
            packet.isOf(HuaweiNotifications.CALL_SERVICE, HuaweiNotifications.CALL_ACTION)

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        if (packet.isOf(HuaweiNotifications.SERVICE, HuaweiNotifications.REPLY)) {
            val (key, text) = HuaweiNotifications.reply(packet.tlv()) ?: return
            val message = sent[key] ?: return
            val reply = message.actions.firstOrNull { it.isReply } ?: return
            actions.perform(message.id, reply.index, text)
            HuaweiNotifications(link, store.capabilities(device.id)).acknowledgeReply()
            return
        }
        val answer = HuaweiNotifications.callAnswer(packet.tlv()) ?: return
        val call = sent.values.lastOrNull { it.categoryOrdinal == NotificationFilter.Category.INCOMING_CALL } ?: return
        val role = if (answer) NotificationActionRole.ANSWER_CALL else NotificationActionRole.DECLINE_CALL
        val action = call.actions.firstOrNull { it.role == role } ?: return
        actions.perform(call.id, action.index, null)
    }

    override fun onConfigChanged() {
        if (!settings.enabled) sent.clear()
    }
}
