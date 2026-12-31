package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** Something that answers what a band sends of its own accord on a held link: its finding the phone, its music buttons, its weather request. */
interface HuaweiBandListener {
    /** Whether [packet] is this listener's to handle. */
    fun handles(packet: HuaweiPacket): Boolean

    suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket)

    /** Runs while [link] is held, and is cancelled when it drops: what the phone sends the band of its own accord, such as the weather. */
    suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {}
}

/**
 * Answers what a band sends of its own accord while a link is held open to it, until the link
 * drops: its battery as it changes, its questions about the phone (answered as the vendor's app
 * would, without anything of the phone's own), and whatever a [HuaweiBandListener] takes.
 */
@Singleton
class HuaweiBandResponder @Inject constructor(
    private val registry: DeviceRegistry,
    private val store: HuaweiStore,
    private val held: HuaweiHeldLinks,
    private val listeners: Set<@JvmSuppressWildcards HuaweiBandListener>,
) {
    private val log = HuaweiLog

    /** Answers what the band sends on [link], until the link drops or this is cancelled. */
    suspend fun answer(device: BleSensorDevice, link: HuaweiLink) {
        link.unsolicited.collect { packet ->
            try {
                handle(device, link, packet)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // One answer that fails is no reason to give up the link, unless its session is gone.
                log.log("unasked ${"%02x/%02x".format(packet.serviceId, packet.commandId)} not answered: ${error::class.simpleName}")
                if (link.isRevoked) held.retire(device.id, link)
            }
        }
    }

    /**
     * Runs each listener's own sending while [link] is held, until it drops. A listener that
     * stops on a revoked session ([HuaweiLink.isRevoked]) retires the link, so the hub dials
     * again and the listener starts over on the next.
     */
    suspend fun serve(device: BleSensorDevice, link: HuaweiLink) {
        coroutineScope {
            val sending = listeners.map { listener ->
                launch {
                    try {
                        listener.whileHeld(device, link)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        log.log("${listener::class.simpleName} stopped: ${error::class.simpleName}")
                        if (link.isRevoked) held.retire(device.id, link)
                    }
                }
            }
            link.awaitLost()
            sending.forEach { it.cancel() }
        }
    }

    internal suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        // A refusal alone is the band answering something: an answer to it is refused back, without end.
        if (packet.isStatusOnly && packet.tlv().int(STATUS) == HuaweiLink.REVOKED) return
        when {
            packet.isOf(HuaweiDeviceConfig.SERVICE, HuaweiDeviceConfig.BATTERY_CHANGED) -> {
                val battery = HuaweiDeviceConfig.battery(packet.tlv())
                battery.percent?.let { registry.updateBatteryLevel(device.id, it) }
                if (battery.charging != null) store.putCharging(device.id, battery.charging)
            }
            packet.isOf(HuaweiPhoneAnswers.SERVICE, HuaweiPhoneAnswers.PHONE_INFO) -> {
                val asked = packet.tlv()
                if (!HuaweiPhoneAnswers.isAcknowledgement(asked)) {
                    val asHuaweiPhone = store.asHuaweiPhone(device.id)
                    link.send(HuaweiPhoneAnswers.SERVICE, HuaweiPhoneAnswers.PHONE_INFO, HuaweiPhoneAnswers.phoneInfo(asked, asHuaweiPhone))
                    if (asHuaweiPhone) log.log("phone info: answered as a Huawei phone")
                }
            }
            packet.isOf(HuaweiPhoneAnswers.SERVICE, HuaweiPhoneAnswers.PERMISSION_CHECK) ->
                link.send(HuaweiPhoneAnswers.SERVICE, HuaweiPhoneAnswers.PERMISSION_CHECK, HuaweiPhoneAnswers.permission(packet.tlv()))
            packet.isOf(HuaweiBandSetup.ACCOUNT, HuaweiBandSetup.SWITCH_ACCOUNT) -> {
                // The wearer agreed to another account on the band: it drops the session with that, so the next is dialled at once.
                log.log("the band switched account, dialling again")
                held.retire(device.id, link)
            }
            HuaweiFeatureConfigCheck.isAsked(packet) ->
                link.send(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG, HuaweiFeatureConfigCheck.upToDate())
            // The band asks whether a firmware update is under way; told it is idle, it stops asking. Plain, as the vendor's app sends it.
            HuaweiOta.isDeviceRequest(packet) ->
                link.send(HuaweiOta.SERVICE, HuaweiOta.DEVICE_REQUEST, HuaweiOta.idle(), sealed = false)
            // A blind experiment (#190): answer the band's home app, which draws the "connect to Huawei Health" card.
            HuaweiWatchHomeConfig.isAsked(packet) -> {
                link.send(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG, HuaweiWatchHomeConfig.acknowledge(packet))
                log.log("datasync from the band's home app acknowledged (experiment)")
            }
            else -> {
                val listener = listeners.firstOrNull { it.handles(packet) }
                if (listener != null) listener.handle(device, link, packet) else noteUnhandled(packet)
            }
        }
    }

    /**
     * Names a DataSync event no app on the phone took, by the band app that sent it and the
     * numbers it carried: structure, so a capture of a band shows which of its apps the phone
     * leaves unanswered (such as one that prompts to install the vendor's app). Nothing else.
     */
    private fun noteUnhandled(packet: HuaweiPacket) {
        if (!packet.isOf(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG)) return
        val body = packet.tlv()
        val sender = HuaweiDataSync.sender(body) ?: return
        log.log("datasync from $sender, not answered: ${HuaweiDataSync.configs(body).joinToString { "${it.id}/${it.action}" }}")
    }

    private companion object {
        const val STATUS = 0x7F
    }
}
