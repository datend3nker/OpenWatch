package tech.mmarca.openwatch.devices.huawei

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What the vendor's app tells a band at every connection to say that it is set up with this
 * phone: the band's newer abilities asked, then its account, the agreements accepted, what the
 * phone's app can do, this phone as the band's main one, its wear status asked, and that it is
 * connected. A band never told stays on its first-run screen, and measures nothing meanwhile.
 *
 * The account is none, unless the wearer named the Huawei ID the vendor's app tied the band to:
 * a band told another account than the one it holds (none included) asks its wearer, then
 * switches and drops the session; named the one it holds, it carries on as it was, with no reset.
 *
 * The question comes first, as in the vendor's app, and its place matters: a Band 11 told the
 * rest without having been asked its abilities on that session revokes the session half a minute
 * in ([HuaweiLink.REVOKED]). Found by taking the vendor app's setup apart on the band; the
 * services, the commands and the file bits asked instead do not do it, nor does an account.
 *
 * Each is sent only where the band has it; an answer that does not come is not waited for past
 * [WAIT], and the device-status one is never answered.
 */
public class HuaweiBandSetup(
    private val link: HuaweiLink,
    private val capabilities: HuaweiCapabilities,
    private val log: (String) -> Unit = {},
) {

    /**
     * Tells the band it is set up; [bandName] is the band's own Bluetooth name, as the vendor's
     * app sends it, and [account] the Huawei ID the wearer named for it, if any.
     */
    public suspend fun complete(bandName: String, nowMillis: Long, account: String? = null) {
        if (has(CONFIG, HuaweiDeviceConfig.EXPAND)) answer(CONFIG, HuaweiDeviceConfig.EXPAND, huaweiTlv { empty(0x01) })
        if (has(ACCOUNT, SEND_ACCOUNT) && has(ACCOUNT, SWITCH_ACCOUNT)) {
            val reply = answer(ACCOUNT, SEND_ACCOUNT, account(optimizedPairing = capabilities.expands(ACCOUNT_PAIRING_BIT), account = account))
            if (reply != null && holdsAnother(reply)) log("setup: the band holds another account and asks its wearer")
        }
        if (has(CONFIG, AGREEMENTS)) answer(CONFIG, AGREEMENTS, agreements(nowMillis))
        if (capabilities.expands(REVERSE_CAPABILITIES_BIT)) answer(CONFIG, REVERSE_CAPABILITIES, reverseCapabilities())
        if (capabilities.expands(MULTI_DEVICE_BIT)) {
            link.send(CONFIG, DEVICE_STATUS, deviceStatus(bandName))
            answer(CONFIG, WEAR_STATUS, huaweiTlv { empty(0x01) })
        }
        if (has(CONFIG, CONNECT_STATUS)) answer(CONFIG, CONNECT_STATUS, huaweiTlv { byte(0x01, 1) })
    }

    private fun holdsAnother(reply: HuaweiPacket): Boolean =
        try {
            reply.tlv().byte(ACCOUNT_DIFFERS) == 1
        } catch (_: HuaweiProtocolException) {
            false
        }

    private fun has(serviceId: Int, commandId: Int): Boolean = capabilities.supports(serviceId, commandId)

    private suspend fun answer(serviceId: Int, commandId: Int, body: HuaweiTlv): HuaweiPacket? =
        try {
            link.request(serviceId, commandId, body, timeout = WAIT)
        } catch (_: HuaweiTimeoutException) {
            log("setup: no answer to %02x/%02x".format(serviceId, commandId))
            null
        }

    public companion object {
        public const val CONFIG: Int = 0x01
        public const val AGREEMENTS: Int = 0x30
        public const val CONNECT_STATUS: Int = 0x35
        public const val WEAR_STATUS: Int = 0x3D
        public const val DEVICE_STATUS: Int = 0x3E
        public const val REVERSE_CAPABILITIES: Int = 0x3F
        public const val ACCOUNT: Int = 0x1A
        public const val SEND_ACCOUNT: Int = 0x05
        public const val SWITCH_ACCOUNT: Int = 0x06

        /** In the band's answer to the account: 1 when it holds another one. */
        private const val ACCOUNT_DIFFERS = 0x02

        public const val MULTI_DEVICE_BIT: Int = 109
        public const val ACCOUNT_PAIRING_BIT: Int = 0xAC
        public const val REVERSE_CAPABILITIES_BIT: Int = 182

        private val WAIT: Duration = 2.seconds

        /**
         * The agreements accepted, each at its version. Huawei Health 17.0.11 sends a Band 11 the
         * first two (a capture of 2026-12-20): the licence at its 2025 version and the device
         * information one. The software update statement is for a watch that updates itself: a GT 4
         * told only the two announced a "Basic Service Statement update" (2026-12-23). A Watch 4 Pro
         * told all three with the licence at its 2023 version announced a licence update after each reboot.
         */
        private val ACCEPTED = listOf(
            "user_license_agreement" to "20250716-20250716-20250716-0",
            "device_information_management" to "20230508-20230508-0-0",
            "software_update_service_statement" to "20230508-20230508-0-0",
        )

        /** What the phone's app says it can do: six bytes of bits, the vendor's app sending nine. */
        private val PHONE_CAPABILITIES = byteArrayOf(0xFD.toByte(), 0xF7.toByte(), 0x33, 0xFA.toByte(), 0x29, 0x37)

        /** The Huawei ID the band is tied to, or none: then the band is the phone's alone. */
        public fun account(optimizedPairing: Boolean, account: String? = null): HuaweiTlv = huaweiTlv {
            if (account.isNullOrEmpty()) byte(0x01, 0) else string(0x01, account)
            if (optimizedPairing) byte(0x03, 1)
        }

        public fun agreements(nowMillis: Long): HuaweiTlv = huaweiTlv {
            child(0x81) {
                for ((name, version) in ACCEPTED) {
                    child(0x82) {
                        string(0x03, name)
                        byte(0x04, 1)
                        string(0x05, version)
                        string(0x06, nowMillis.toString())
                    }
                }
            }
        }

        public fun reverseCapabilities(): HuaweiTlv = huaweiTlv { bytes(0x01, PHONE_CAPABILITIES) }

        /** This phone as the band's main one. */
        public fun deviceStatus(bandName: String): HuaweiTlv = huaweiTlv {
            byte(0x01, 1)
            string(0x02, bandName)
            byte(0x03, 0)
        }
    }
}
