package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The band's camera app as a remote shutter for the phone: offered on every held link where
 * the band has it, its asks passed to the camera screen ([events]), and the screen opened when
 * the band asks while it is closed. The screen says when it is ready and when it goes
 * ([screenOpen]), which each band is told.
 */
@Singleton
class HuaweiCameraRelay internal constructor(
    private val context: Context,
    private val registry: DeviceRegistry,
    private val store: HuaweiStore,
    private val held: HuaweiHeldLinks,
    private val sdk: Int,
) : HuaweiBandListener {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        registry: DeviceRegistry,
        store: HuaweiStore,
        held: HuaweiHeldLinks,
    ) : this(context, registry, store, held, Build.VERSION.SDK_INT)

    private val log = HuaweiLog
    private val open = AtomicBoolean(false)
    private val _events = MutableSharedFlow<HuaweiCameraEvent>(extraBufferCapacity = 8)

    /** What the bands' camera apps ask, for the camera screen. */
    val events: SharedFlow<HuaweiCameraEvent> = _events.asSharedFlow()

    /** Whether the band said it has a camera app, on a phone whose camera the screen drives. */
    fun available(deviceId: String): Boolean =
        sdk >= Build.VERSION_CODES.Q && HuaweiCameraRemote.available(store.capabilities(deviceId))

    override fun handles(packet: HuaweiPacket): Boolean = packet.isOf(HuaweiCameraRemote.SERVICE, HuaweiCameraRemote.STATUS)

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        link.send(HuaweiCameraRemote.SERVICE, HuaweiCameraRemote.STATUS, HuaweiCameraRemote.ok())
        val event = HuaweiCameraRemote.event(packet.tlv()) ?: return
        log.log("camera: the band asks to ${event.name.lowercase()}")
        if (event == HuaweiCameraEvent.OPEN && !open.get()) openScreen()
        _events.tryEmit(event)
    }

    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        if (!available(device.id)) return
        link.send(HuaweiCameraRemote.SERVICE, HuaweiCameraRemote.SETUP, HuaweiCameraRemote.setup(HuaweiCameraRemote.ENABLE))
        if (open.get()) link.send(HuaweiCameraRemote.SERVICE, HuaweiCameraRemote.SETUP, HuaweiCameraRemote.setup(HuaweiCameraRemote.STARTED))
    }

    /** The camera screen is ready ([isOpen]) or gone: each band with a camera app is told. */
    suspend fun screenOpen(isOpen: Boolean) {
        open.set(isOpen)
        val state = if (isOpen) HuaweiCameraRemote.STARTED else HuaweiCameraRemote.STOPPED
        for (device in registry.devices) {
            if (!available(device.id)) continue
            val link = held.grantedLink(device.id) ?: continue
            runCatching { link.send(HuaweiCameraRemote.SERVICE, HuaweiCameraRemote.SETUP, HuaweiCameraRemote.setup(state)) }
        }
    }

    /** Opens the camera screen; Android lets an app with an associated device do so from the background. */
    private fun openScreen() {
        val intent = Intent(ACTION_CAMERA).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure { log.log("camera screen not opened: ${it::class.simpleName}") }
    }

    companion object {
        /** The camera screen's action, which the app's camera activity takes. */
        const val ACTION_CAMERA = "tech.mmarca.openwatch.action.BAND_CAMERA"
    }
}
