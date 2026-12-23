package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HuaweiPhoneControlsTest {

    @Test
    fun `the music screen's buttons, by the last byte of their value`() {
        assertEquals(HuaweiMusicButton.PLAY, HuaweiPhoneControls.button(huaweiTlv { byte(0x01, 1) }))
        assertEquals(HuaweiMusicButton.NEXT, HuaweiPhoneControls.button(huaweiTlv { bytes(0x01, byteArrayOf(0, 4)) }))
        assertEquals(HuaweiMusicButton.LEFT_SCREEN, HuaweiPhoneControls.button(huaweiTlv { byte(0x01, 100) }))
        assertNull(HuaweiPhoneControls.button(huaweiTlv { byte(0x01, 9) }))
        assertNull(HuaweiPhoneControls.button(huaweiTlv { }))
    }

    @Test
    fun `a volume the band's crown sets, by the last byte, and none for a button alone`() {
        assertEquals(9, HuaweiPhoneControls.volume(huaweiTlv { byte(0x02, 9) }))
        assertEquals(200, HuaweiPhoneControls.volume(huaweiTlv { bytes(0x02, byteArrayOf(0, 200.toByte())) }))
        assertNull(HuaweiPhoneControls.volume(huaweiTlv { byte(0x01, 1) }))
    }

    @Test
    fun `what plays is sent with Android's playback state and the volume`() {
        val info = HuaweiPhoneControls.info(HuaweiMusicState("Artist", "Song", playing = true, maxVolume = 15, volume = 7))

        assertEquals("Artist", info.string(0x01))
        assertEquals("Song", info.string(0x02))
        assertEquals(3, info.byte(0x03))
        assertEquals(15, info.byte(0x04))
        assertEquals(7, info.byte(0x05))
        assertEquals(2, HuaweiPhoneControls.info(HuaweiMusicState(null, null, false, 15, 0)).byte(0x03))
        assertEquals(0x186A0, HuaweiPhoneControls.ok().int(0x7F))
    }

    @Test
    fun `the band asks the phone to ring, or to stop`() {
        assertEquals(true, HuaweiPhoneControls.findPhone(huaweiTlv { bool(0x01, true) }))
        assertEquals(false, HuaweiPhoneControls.findPhone(huaweiTlv { bool(0x01, false) }))
    }
}
