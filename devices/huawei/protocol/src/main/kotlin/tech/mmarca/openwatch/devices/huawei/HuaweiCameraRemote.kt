package tech.mmarca.openwatch.devices.huawei

/** What the band's camera app asks of the phone's camera. */
public enum class HuaweiCameraEvent { OPEN, SHOOT, CLOSE }

/**
 * The band's camera app, a remote shutter for the phone's camera (service 1): the phone offers
 * it ([ENABLE]) and says when its camera is ready ([STARTED]) or gone ([STOPPED]); the band asks
 * to open the camera, to take a picture, and to close it ([STATUS]), each answered "done".
 */
public object HuaweiCameraRemote {
    public const val SERVICE: Int = 0x01
    public const val STATUS: Int = 0x29
    public const val SETUP: Int = 0x2A

    public const val ENABLE: Int = 0
    public const val STARTED: Int = 1
    public const val STOPPED: Int = 2

    private const val OK = 0x186A0

    public fun available(capabilities: HuaweiCapabilities): Boolean =
        capabilities.supports(SERVICE, STATUS) && capabilities.supports(SERVICE, SETUP)

    public fun setup(state: Int): HuaweiTlv = huaweiTlv { byte(0x01, state) }

    public fun ok(): HuaweiTlv = huaweiTlv { int(0x7F, OK) }

    public fun event(body: HuaweiTlv): HuaweiCameraEvent? = when (body.byte(0x01)) {
        1 -> HuaweiCameraEvent.OPEN
        2 -> HuaweiCameraEvent.SHOOT
        3 -> HuaweiCameraEvent.CLOSE
        else -> null
    }
}
