package tech.mmarca.openwatch.devices.huawei

import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/** Songs sent to a watch with music of its own, which asks each one's title and artist as it takes it. */
class HuaweiMusicUploadTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    @Test
    fun `the formats are read a byte after another while the top bit says one follows`() {
        assertEquals(listOf("mp3", "aac"), HuaweiMusicUpload.formats(byteArrayOf(0x05)))
        // mp3 and wav, then m4a and flac; the third byte is not read, the second having no top bit.
        assertEquals(listOf("mp3", "wav", "m4a", "flac"), HuaweiMusicUpload.formats(byteArrayOf(0x83.toByte(), 0x0C, 0x01)))
    }

    @Test
    fun `a song is sent as a music file and its title and artist answer the watch's question`() = runTest {
        val band = FakeHuaweiBand()
        band.commands[0x25 to 0x04] = { huaweiTlv { short(0x01, 0); int(0x02, 900_000); bytes(0x03, byteArrayOf(0x05)); short(0x04, 500); short(0x05, 12) } }
        val uploads = band.takeFiles { name -> band.push(0x25, 0x09, huaweiTlv { short(0x01, 13); string(0x02, name) }) }
        val song = HuaweiMusicTrack("Harbour.mp3", "Harbour", "The Band", Random(3).nextBytes(3_000))

        val space = band.withHuaweiLink { link ->
            HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
            val music = HuaweiMusicUpload(link, infoWait = 5.seconds)
            music.space().also { music.send(song) }
        }

        assertEquals(listOf("mp3", "aac"), space.formats)
        assertEquals(12, space.count)
        assertEquals(500, space.maxCount)
        assertArrayEquals(song.bytes, uploads.files.getValue("Harbour.mp3"))
        assertEquals(HuaweiFileUpload.MUSIC, uploads.infos.single().byte(0x03))
        val answer = band.received.last { it.isOf(0x25, 0x09) }.tlv()
        assertEquals(13, answer.int(0x01))
        assertEquals("Harbour", answer.string(0x03))
        assertEquals("The Band", answer.string(0x04))
    }
}
