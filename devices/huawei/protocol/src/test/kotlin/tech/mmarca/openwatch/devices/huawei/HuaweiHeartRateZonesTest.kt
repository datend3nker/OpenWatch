package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HuaweiHeartRateZonesTest {

    private val reserve = HuaweiZones(listOf(60, 99, 112, 138, 177), maxBpm = 190, restingBpm = 60)
    private val maximum = HuaweiZones(listOf(1, 109, 122, 147, 183), maxBpm = 190, restingBpm = null)

    @Test
    fun `an older band takes the zones in a fitness setting, by the reserve where it has the extended one`() {
        val extended = HuaweiCapabilities(mapOf(0x07 to setOf(0x13, 0x21)), ByteArray(0), 0)
        val setting = HuaweiHeartRateZones.setting(reserve, extended)
        val body = setting.body.child(0x81)!!

        assertTrue(setting.isOf(0x07, 0x21))
        assertEquals(listOf(60, 99, 112, 138, 177), (0x02..0x06).map { body.byte(it) })
        assertEquals(190, body.byte(0x07))
        assertEquals(1, body.byte(0x0A))
        assertEquals(60, body.byte(0x0C))
        assertEquals(listOf(60, 99, 112, 138, 177), (0x0D..0x11).map { body.byte(it) })

        val simple = HuaweiHeartRateZones.setting(reserve, HuaweiCapabilities(mapOf(0x07 to setOf(0x13)), ByteArray(0), 0))
        assertTrue(simple.isOf(0x07, 0x13))
        assertNull(simple.body.child(0x81)!!.byte(0x0C))
        assertNull(simple.body.child(0x81)!!.byte(0x0A))
    }

    @Test
    fun `a band with the track ability takes them as a P2P sub-message, its header little-endian`() {
        val message = HuaweiHeartRateZones.trackMessage(maximum, messageId = 7)
        val header = ByteBuffer.wrap(message, 0, 36).order(ByteOrder.LITTLE_ENDIAN)

        assertEquals(2, header.int)
        assertEquals(1, header.int)
        assertEquals(message.size, header.int)
        assertEquals(0, header.int)
        assertEquals(7, header.int)
        assertEquals(HuaweiHeartRateZones.trackBody(maximum).encode().toList(), message.copyOfRange(36, message.size).toList())
    }

    @Test
    fun `the zones are laid out as the vendor's app sent them, every posture and method, in its order`() {
        // Huawei Health's message of 2026-12-20, upright part: its 50 to 90 percent of 190 by the
        // maximum, and the reserve and threshold slots it fills from 190 and a resting 60.
        val vendor = HuaweiZones(listOf(95, 114, 133, 152, 171), maxBpm = 190, restingBpm = null)
        val body = HuaweiHeartRateZones.trackBody(vendor)

        val order = (0x02..0x11).toList() + (0x3F..0x44).toList() + (0x12..0x3E).toList()
        assertEquals(order, body.entries.map { it.tag })
        assertEquals(listOf(95, 114, 133, 152, 171, 190), (0x02..0x07).map { body.byte(it) })
        assertEquals(listOf(190, 0, 190, 60), listOf(0x09, 0x0A, 0x0B, 0x0C).map { body.byte(it) })
        assertEquals(listOf(137, 156, 169, 174, 184), (0x0D..0x11).map { body.byte(it) })
        assertEquals(listOf(171, 174, 166, 152, 137, 115), (0x3F..0x44).map { body.byte(it) })
        // Each other posture: no warning, the method, the limit, the same zones, the maximum, the resting rate, the reserve's slots.
        for (first in listOf(0x12, 0x21, 0x30)) {
            assertEquals(listOf(0, 0, 190, 95, 114, 133, 152, 171, 190, 60, 137, 156, 169, 174, 184), (first until first + 15).map { body.byte(it) })
        }
    }

    @Test
    fun `with a resting rate OpenWatch's zones fill the reserve slots too, and the method says reserve`() {
        val body = HuaweiHeartRateZones.trackBody(reserve)

        assertEquals(1, body.byte(0x0A))
        assertEquals(60, body.byte(0x0C))
        assertEquals(listOf(60, 99, 112, 138, 177), (0x0D..0x11).map { body.byte(it) })
        assertEquals(1, body.byte(0x13))
    }

    @Test
    fun `which way a band takes zones, if any`() {
        assertTrue(HuaweiHeartRateZones.overTrack(Band11.CAPABILITIES))
        assertTrue(HuaweiHeartRateZones.available(Band11.CAPABILITIES))
        assertFalse(HuaweiHeartRateZones.available(HuaweiCapabilities.NONE))
    }

    @Test
    fun `the band's live heart rate is switched on and off, and its readings read, none left as 255`() {
        assertEquals(1, HuaweiLiveHeartRate.switch(on = true).byte(0x01))
        assertEquals(2, HuaweiLiveHeartRate.switch(on = false).byte(0x01))
        // As the band sent it on 2026-12-20: 81{82{03=4b 04=6b27a75d 05=01}}, and one with no reading.
        val body = huaweiTlv {
            child(0x81) {
                child(0x82) { byte(0x03, 0x4B); int(0x04, 0x6B27A75D); byte(0x05, 1) }
                child(0x82) { byte(0x03, 0xFF); int(0x04, 0x6B27A762); byte(0x05, 1) }
            }
        }

        val readings = HuaweiLiveHeartRate.readings(body)

        assertEquals(listOf(75), readings.map { it.bpm })
        assertEquals(0x6B27A75DL, readings.single().epochSecond)
        assertTrue(HuaweiLiveHeartRate.available(Band11.CAPABILITIES))
    }
}
