package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's location fixes as a band's workout takes them. */
class HuaweiGpsTest {

    private fun double(bytes: ByteArray?) = ByteBuffer.wrap(bytes!!).order(ByteOrder.LITTLE_ENDIAN).double

    @Test
    fun `the band says what it takes, and a fix carries that with its span and the distance moved`() {
        val support = HuaweiGps.support(huaweiTlv { child(0x81) { byte(0x02, 0x1F or 0x80) } })
        assertEquals(HuaweiGpsSupport(speed = true, distance = true, altitude = true, totalDistance = true, latLon = true, accuracy = true), support)

        val previous = HuaweiGpsFix(1_766_000_000_000, 40.0, -3.0)
        val fix = HuaweiGpsFix(1_766_000_002_000, 40.0001, -3.0002, altitude = 655.4, speed = 3.2f, bearing = 90f, accuracy = 4.5f)
        val entry = HuaweiGps.data(fix, previous, 18.7f, 240.2f, support).child(0x81)!!.child(0x82)!!

        assertEquals(3, entry.int(0x03))
        assertEquals(18, entry.int(0x04))
        assertEquals(655, entry.int(0x05))
        assertEquals(240, entry.int(0x06))
        assertEquals(1_766_000_000, entry.int(0x07))
        assertEquals(1_766_000_002, entry.int(0x08))
        assertEquals(40.0001, double(entry.bytes(0x09)), 1e-9)
        assertEquals(-3.0002, double(entry.bytes(0x0A)), 1e-9)
        assertNull(entry.bytes(0x0D))
        assertEquals(4.5, double(entry.bytes(0x0E)), 1e-6)
    }

    @Test
    fun `a first fix covers a second, and the band's ask reads as start or stop`() {
        val entry = HuaweiGps.data(HuaweiGpsFix(10_000, 1.0, 2.0), null, 0f, 0f, HuaweiGpsSupport(latLon = true)).child(0x81)!!.child(0x82)!!
        assertEquals(9, entry.int(0x07))
        assertEquals(10, entry.int(0x08))
        assertNull(entry.bytes(0x06))
        assertTrue(HuaweiGps.asksToStart(huaweiTlv { byte(0x01, 1) }))
        assertFalse(HuaweiGps.asksToStart(huaweiTlv { byte(0x01, 0) }))
        assertTrue(HuaweiGps.available(Band11.CAPABILITIES))
    }

    @Test
    fun `the band is told whether the phone lends its GPS, and its ask for the position refused, as the vendor's app does`() {
        // The vendor's app's own bytes: 01=FF 02=01, and 7F=100001 to the band's ask without a location.
        assertEquals("0101ff020101", HuaweiGps.lends(true).encode().toHex())
        assertEquals("0101ff020100", HuaweiGps.lends(false).encode().toHex())
        assertEquals(0x186A1, HuaweiGps.noPosition().int(0x7F))
        assertTrue(HuaweiGps.takesLending(Band11.CAPABILITIES))
    }

    @Test
    fun `the phone's position goes as the vendor's app sends it, and an approximate one to two decimals`() {
        val body = HuaweiGps.position(1_797_768_534_900, 40.123456, -3.654321)
        // The time in seconds, then the longitude and the latitude, as eight bytes least significant first.
        assertEquals(listOf(0x01, 0x03, 0x02), body.entries.map { it.tag })
        assertEquals(1_797_768_534, body.int(0x01))
        assertEquals(-3.654321, double(body.bytes(0x03)), 1e-9)
        assertEquals(40.123456, double(body.bytes(0x02)), 1e-9)
        assertEquals(40.12, HuaweiGps.roundedDegrees(40.123456), 1e-9)
        assertEquals(-3.65, HuaweiGps.roundedDegrees(-3.654321), 1e-9)
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
