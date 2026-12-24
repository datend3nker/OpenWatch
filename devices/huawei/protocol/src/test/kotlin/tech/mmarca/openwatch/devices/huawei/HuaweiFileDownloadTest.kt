package tech.mmarca.openwatch.devices.huawei

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A file over the band's newer file service: asked for, streamed in blocks, closed. */
class HuaweiFileDownloadTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiFileDownload) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, null, true).run()
        body(HuaweiFileDownload(link))
    }

    @Test
    fun `a file comes whole across several blocks, each in several messages`() = runTest {
        val file = ByteArray(10_000) { (it * 31).toByte() }
        val band = FakeHuaweiBand().apply { serveFiles({ _, _ -> file }, maxBlock = 4096, burst = 700) }
        val progress = mutableListOf<Int>()

        val read = session(band) { it.download("sequence_data", HuaweiFileType.SEQUENCE_DATA, 100, 200, dictionary = 700013) { have, _ -> progress += have } }

        assertArrayEquals(file, read)
        assertEquals(10_000, progress.last())
        assertEquals(3, band.received.count { it.isOf(0x2C, 0x04) })
        val asked = band.received.first { it.isOf(0x2C, 0x01) }.tlv()
        assertEquals("sequence_data", asked.string(0x01))
        assertEquals(0x16, asked.byte(0x02))
        assertEquals(700013, asked.int(0x0C))
        assertEquals(listOf(0, 4096, 8192), band.received.filter { it.isOf(0x2C, 0x04) }.map { it.tlv().int(0x02) })
        assertTrue(band.received.last().isOf(0x2C, 0x06))
        assertEquals(1, band.received.last().tlv().byte(0x02))
    }

    @Test
    fun `a band that takes block requests unsealed is asked so, and its blocks come unsealed`() = runTest {
        val file = ByteArray(300) { it.toByte() }
        val band = FakeHuaweiBand().apply { serveFiles({ _, _ -> file }, unsealedBlocks = true) }

        assertArrayEquals(file, session(band) { it.download("rrisqi_data.bin", HuaweiFileType.RRI, 1, 2) })
    }

    @Test
    fun `a band with nothing for the range hands over nothing`() = runTest {
        val band = FakeHuaweiBand().apply { serveFiles({ _, _ -> null }) }

        assertEquals(0, session(band) { it.download("sequence_data", HuaweiFileType.SEQUENCE_DATA, 1, 2) }.size)
        assertTrue(band.received.none { it.isOf(0x2C, 0x03) })
    }

    @Test
    fun `a band that stops sending fails the download`() = runTest {
        val band = FakeHuaweiBand().apply {
            serveFiles({ _, _ -> ByteArray(100) })
            commands[0x2C to 0x04] = { null }
        }

        try {
            session(band) { it.download("sequence_data", HuaweiFileType.SEQUENCE_DATA, 1, 2) }
            fail("downloaded")
        } catch (silent: HuaweiTimeoutException) {
            // As it should.
        }
    }
}
