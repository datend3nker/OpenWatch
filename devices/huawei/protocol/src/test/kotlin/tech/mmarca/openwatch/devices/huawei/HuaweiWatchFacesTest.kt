package tech.mmarca.openwatch.devices.huawei

import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A band's watch faces: listed, made current, deleted, and installed from a face file. */
class HuaweiWatchFacesTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")
    private val faces = mutableListOf(
        HuaweiWatchFace("1001", "1.0", current = true, factory = true, title = "Classic"),
        HuaweiWatchFace("1002", "1.0", current = false, factory = false, title = "Sport"),
    )

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiWatchFaces) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
        body(HuaweiWatchFaces(link, Band11.CAPABILITIES, Random(1)))
    }

    @Test
    fun `the band's faces read with their titles, one made current and one deleted`() = runTest {
        val band = FakeHuaweiBand().apply { keepWatchFaces(faces) }

        val (screen, listed) = session(band) { watchFaces ->
            assertTrue(watchFaces.available)
            val listed = watchFaces.list()
            watchFaces.activate(listed[1])
            watchFaces.delete(listed[0])
            watchFaces.screen() to listed
        }

        assertEquals(HuaweiScreen(194, 368, "2.1"), screen)
        assertEquals(listOf("Classic" to true, "Sport" to false), listed.map { it.title to it.current })
        assertTrue(listed[0].factory)
        assertEquals(listOf("1002"), faces.map { it.fileName })
        assertTrue(faces.single().current)
    }

    @Test
    fun `a face file is read for its screen and face, installed, confirmed and made current`() = runTest {
        val face = Random(3).nextBytes(1_500)
        val file = HuaweiWatchFacePackage.read(watchFaceFile("HWHD07", face))!!
        assertEquals("Plain", file.title)
        assertEquals("1.2", file.version)
        assertArrayEquals(face, file.face)
        assertTrue(file.fits(HuaweiScreen(194, 368, "2.1")))
        assertFalse(file.fits(HuaweiScreen(454, 454, "2.1")))
        val band = FakeHuaweiBand()
        val uploads = band.keepWatchFaces(faces)

        session(band) { it.install(file) }

        val installed = faces.single { it.title == "Installed" }
        assertTrue(installed.current)
        assertArrayEquals(face, uploads.files["${installed.fileName}_1.0.0"])
        assertEquals(installed.fileName, uploads.infos.single().string(0x05))
        assertTrue(band.received.any { it.isOf(0x27, 0x05) && it.tlv().int(0x7F) == 100_000 })
    }

    @Test
    fun `anything but a face file is not taken for one`() {
        assertNull(HuaweiWatchFacePackage.read(ByteArray(100)))
        assertNull(HuaweiWatchFacePackage.read(watchFaceFile("HWHD07", ByteArray(3)).copyOf(40)))
    }
}
