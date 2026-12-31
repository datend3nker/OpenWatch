package tech.mmarca.openwatch.devices.huawei

/**
 * Service 0x09, OTA: the band's firmware updates. The band asks the phone of its own accord
 * whether an update is under way ([DEVICE_REQUEST]), about half a minute in and again and again
 * while it goes unanswered. The vendor's app answers that nothing is updating, which this phone
 * always is, since it offers no update; answered, the band stops asking.
 *
 * The exchange is plain, not sealed, as the vendor's app sends it.
 */
public object HuaweiOta {
    public const val SERVICE: Int = 0x09
    public const val DEVICE_REQUEST: Int = 0x0F

    /** Whether [packet] is the band's OTA device request. */
    public fun isDeviceRequest(packet: HuaweiPacket): Boolean = packet.isOf(SERVICE, DEVICE_REQUEST)

    /** The answer: nothing is updating, as the vendor's app answers when it is idle. */
    public fun idle(): HuaweiTlv = huaweiTlv { int(0x7F, IDLE) }

    private const val IDLE = 100_000
}
