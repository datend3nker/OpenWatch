package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** DataSync's config messages, and finding the band over them. */
class HuaweiDataSyncTest {

    @Test
    fun `a config message names both apps and carries each setting by number`() {
        val body = HuaweiDataSync.config("phone.app", "band.app", listOf(HuaweiDataSyncConfig(7, 2, byteArrayOf(1)), HuaweiDataSyncConfig(8, 1)))

        assertEquals("phone.app", body.string(0x01))
        assertEquals("band.app", body.string(0x02))
        val entries = body.child(0x83)!!.children(0x84)
        assertEquals(listOf(7, 8), entries.map { it.int(0x05) })
        assertEquals(4, entries[0].bytes(0x05)!!.size)
        assertEquals(listOf(2, 1), entries.map { it.byte(0x06) })
        assertArrayEquals(byteArrayOf(1), entries[0].bytes(0x07))
        assertNull(entries[1].bytes(0x07))
    }

    @Test
    fun `the band's answer reads back, and none where it reports a failure`() {
        val answer = HuaweiDataSync.config(HuaweiFindBand.BAND_APP, "phone.app", listOf(HuaweiDataSyncConfig(HuaweiFindBand.CONFIG_ID, 4)))

        assertEquals(4, HuaweiFindBand.bandSays(answer))
        assertNull(HuaweiFindBand.bandSays(HuaweiDataSync.config("other", "phone.app", listOf(HuaweiDataSyncConfig(HuaweiFindBand.CONFIG_ID, 4)))))
        val failed = huaweiTlv { string(0x01, HuaweiFindBand.BAND_APP); int(0x7F, 100_001) }
        assertTrue(HuaweiDataSync.configs(failed).isEmpty())
    }

    @Test
    fun `finding starts and stops the band's alert, where the band has both bits`() {
        val start = HuaweiFindBand.alert(on = true).child(0x83)!!.child(0x84)!!
        assertEquals(HuaweiFindBand.CONFIG_ID, start.int(0x05))
        assertEquals(2, start.byte(0x06))
        assertEquals(1, HuaweiFindBand.alert(on = false).child(0x83)!!.child(0x84)!!.byte(0x06))
        assertEquals("findDevice", HuaweiFindBand.alert(on = true).string(0x02))

        assertTrue(HuaweiFindBand.available(Band11.CAPABILITIES))
        assertFalse(HuaweiFindBand.available(HuaweiCapabilities.NONE))
    }
}
