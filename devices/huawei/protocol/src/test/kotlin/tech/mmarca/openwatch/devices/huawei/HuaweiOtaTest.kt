package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band's OTA device request, answered on the phone as the vendor's app answers when idle. */
class HuaweiOtaTest {

    @Test
    fun `the band's OTA device request is recognised`() {
        assertTrue(HuaweiOta.isDeviceRequest(HuaweiPacket(0x09, 0x0F, huaweiTlv { int(0x7F, 1) }.encode())))
    }

    @Test
    fun `another OTA command, or another service, is no device request`() {
        assertFalse(HuaweiOta.isDeviceRequest(HuaweiPacket(0x09, 0x0E, huaweiTlv { int(0x7F, 1) }.encode())))
        assertFalse(HuaweiOta.isDeviceRequest(HuaweiPacket(0x37, 0x0F, huaweiTlv { int(0x7F, 1) }.encode())))
    }

    @Test
    fun `the idle answer reports nothing is updating`() {
        assertEquals(100_000, HuaweiOta.idle().int(0x7F))
    }
}
