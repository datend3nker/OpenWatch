package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Test

/** A picture in the band's own format, and the photo face's info message. */
class HuaweiPhotoFaceTest {

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test
    fun `an ARGB picture is its header, then its pixels, a run of four or more as one`() {
        val red = 0xFFFF0000.toInt()
        val picture = HuaweiPhotoFace.encode(3, 2, intArrayOf(0, 0, 0, 0, red, red), option = 0)
        // Magic and format big-endian, the size little-endian.
        assertEquals("452388880300" + "0200", picture.copyOf(8).hex())
        assertEquals("89674523" + "00000000" + "04000000" + "0000ffff" + "0000ffff", picture.copyOfRange(8, picture.size).hex())
        assertEquals("4523", HuaweiPhotoFace.encode(1, 1, intArrayOf(0), option = 1).copyOf(2).hex())
        assertEquals("8808", HuaweiPhotoFace.encode(1, 1, intArrayOf(0), option = 1).copyOfRange(2, 4).hex())
    }

    @Test
    fun `an RGB565 picture goes in pairs, a long run as the marker, the pixel twice and the pairs`() {
        val white = 0xFFFFFFFF.toInt()
        val blue = 0xFF0000FF.toInt()
        // Ten white, then one blue: ten is even, so all ten go as a run of five pairs.
        val picture = HuaweiPhotoFace.encode(11, 1, IntArray(10) { white } + blue, option = 2)
        assertEquals("4523" + "65f5" + "0b00" + "0100", picture.copyOf(8).hex())
        // The run: marker, white twice, five pairs; then the lone blue with an empty pixel.
        assertEquals("89674523" + "ffff" + "ffff" + "05000000" + "1f00" + "0000", picture.copyOfRange(8, picture.size).hex())

        // An odd run of three leaves its last to pair with the next: two whites written out, then white and blue.
        val odd = HuaweiPhotoFace.encode(4, 1, intArrayOf(white, white, white, blue), option = 2)
        assertEquals("ffff" + "ffff" + "ffff" + "1f00", odd.copyOfRange(8, odd.size).hex())
    }

    @Test
    fun `the photo info names the background in the face's layout`() {
        val info = HuaweiPhotoFace.info("bg_1.png", HuaweiPhotoParams(imageType = 2, imageOption = 2, position = 1, style = 3, valueType = 4))
        assertEquals(1, info.byte(0x01))
        assertEquals("bg_1.png", info.child(0x82)!!.child(0x83)!!.string(0x05))
        assertEquals(listOf(1, 3, 4), listOf(info.byte(0x06), info.byte(0x07), info.byte(0x09)))
    }
}
