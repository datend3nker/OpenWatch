package tech.mmarca.openwatch.devices.huawei

import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Test

/** A file sent to the band, as the band leads it piece by piece. */
class HuaweiFileUploadTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")
    private val bytes = Random(7).nextBytes(2_345)

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiFileUpload) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
        body(HuaweiFileUpload(link))
    }

    @Test
    fun `a watch face goes over in sealed units, its name and version said, and the progress heard`() = runTest {
        val band = FakeHuaweiBand()
        val uploads = band.takeFiles(unitSize = 300, pieceSize = 1000)
        val progress = mutableListOf<Int>()

        session(band) { it.upload(HuaweiUploadFile("Face_1.0.2", HuaweiFileUpload.WATCH_FACE, bytes, watchFace = "Face" to "1.0.2"), progress::add) }

        assertArrayEquals(bytes, uploads.files["Face_1.0.2"])
        val info = uploads.infos.single()
        assertEquals(2_345, info.int(0x02))
        assertEquals("1.0.2", info.string(0x06))
        assertEquals(listOf(0, 42, 85, 100), progress)
        // Each piece in units of at most 300 bytes and a six-byte head.
        assertEquals(4 + 4 + 2, band.received.count { it.isOf(0x28, 0x06) })
    }

    @Test
    fun `a band that takes the data plain is sent it plain, and the units carry their place`() = runTest {
        val band = FakeHuaweiBand()
        val uploads = band.takeFiles(unitSize = 1000, pieceSize = 2000, plain = true)

        session(band) { it.upload(HuaweiUploadFile("data.bin", HuaweiFileUpload.FIRMWARE_OR_DATA, bytes)) }

        assertArrayEquals(bytes, uploads.files["data.bin"])
        val units = HuaweiFileUpload.units(bytes, from = 2000, size = 345, unitSize = 300, fileId = 5)
        assertEquals(listOf(306, 51), units.map { it.size })
        assertEquals(listOf(5, 1), listOf(units[1][0].toInt(), units[1][1].toInt()))
        assertEquals(2300, java.nio.ByteBuffer.wrap(units[1], 2, 4).int)
    }

    @Test
    fun `a band that refuses the file says its code`() = runTest {
        val band = FakeHuaweiBand()
        band.takeFiles(refuse = 140_004)

        try {
            session(band) { it.upload(HuaweiUploadFile("Face_1.0", HuaweiFileUpload.WATCH_FACE, bytes)) }
            fail("taken")
        } catch (refused: HuaweiUploadRefusedException) {
            assertEquals(140_004, refused.code)
        }
        assertThrows(HuaweiUploadRefusedException::class.java) { throw HuaweiUploadRefusedException(null) }
    }
}
