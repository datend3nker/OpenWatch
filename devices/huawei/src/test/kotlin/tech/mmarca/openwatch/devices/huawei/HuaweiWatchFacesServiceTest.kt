package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** A face file checked against the band's screen before it is sent. */
class HuaweiWatchFacesServiceTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val faces = mutableListOf(HuaweiWatchFace("1001", "1.0", current = true, factory = true, title = "Classic"))
    private val backgrounds = mutableListOf<String>()
    private var photoType = 2
    private val radio = FakeHuaweiRadio().apply { configure = { it.keepWatchFaces(faces, photoType = photoType, backgrounds = backgrounds) } }
    private val sessions = HuaweiSessions(radio, store, HuaweiHeldLinks())

    /** Pictures as the phone would fit them: any bytes but "none" read, as the screen's size of one colour. */
    private val pictures = object : HuaweiPictures {
        override fun fit(image: ByteArray, width: Int, height: Int) = if (image.decodeToString() == "none") null else IntArray(width * height) { 0xFF336699.toInt() }
        override fun png(width: Int, height: Int, pixels: IntArray) = "png".toByteArray()
    }
    private val service = HuaweiWatchFacesService(registry, sessions, store, pictures)

    private suspend fun paired(): String {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val band = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        return (onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded).device.id
    }

    @Test
    fun `a face for the band's screen is installed, one for another screen or no face at all is not sent`() = runTest {
        val id = paired()
        assertTrue(service.available(id))

        assertEquals(HuaweiFaceInstall.NOT_A_FACE, service.install(id, ByteArray(64)) {})
        assertEquals(HuaweiFaceInstall.WRONG_SCREEN, service.install(id, watchFaceFile("HWHD02", Random(1).nextBytes(500))) {})
        assertEquals(1, service.shelf(id).faces.size)
        assertEquals(HuaweiFaceInstall.INSTALLED, service.install(id, watchFaceFile("HWHD07", Random(2).nextBytes(500))) {})
        assertEquals(listOf("Classic", "Installed"), service.shelf(id).faces.map { it.title })
    }

    @Test
    fun `a picture goes to the photo face in the band's format under a new name, and the face is made current`() = runTest {
        faces += HuaweiWatchFace("2002", "1.0", current = false, factory = true, title = "Gallery", photo = true)
        val id = paired()

        assertEquals(HuaweiPhotoSet.NOT_A_PICTURE, service.setPhoto(id, "none".toByteArray()) {})
        assertEquals(HuaweiPhotoSet.SET, service.setPhoto(id, "photo".toByteArray()) {})

        assertTrue(backgrounds.single().startsWith("bg_"))
        val picture = radio.sessions.last().first.let { band -> band.received.filter { it.isOf(0x28, 0x02) }.last().tlv() }
        assertEquals(HuaweiFileUpload.BACKGROUND, picture.byte(0x03))
        assertTrue(faces.single { it.photo }.current)
    }

    @Test
    fun `a band without a photo face gets no picture`() = runTest {
        val id = paired()

        assertEquals(HuaweiPhotoSet.NO_PHOTO_FACE, service.setPhoto(id, "photo".toByteArray()) {})
        assertTrue(backgrounds.isEmpty())
    }
}
