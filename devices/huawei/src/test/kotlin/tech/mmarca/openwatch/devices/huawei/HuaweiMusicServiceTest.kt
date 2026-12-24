package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** Songs checked against what the simulated watch plays and keeps before any is sent. */
class HuaweiMusicServiceTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val sessions = HuaweiSessions(radio, store, HuaweiHeldLinks())
    private val service = HuaweiMusicService(registry, store, sessions)
    private lateinit var uploads: FakeUploads

    private fun song(name: String) = HuaweiMusicTrack(name, name.substringBefore('.'), "", ByteArray(800))

    private suspend fun paired(count: Int = 2, most: Int = 3): String {
        radio.configure = { band ->
            band.commands[0x25 to 0x04] = { huaweiTlv { short(0x01, 0); bytes(0x03, byteArrayOf(0x01)); short(0x04, most); short(0x05, count) } }
            uploads = band.takeFiles()
        }
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val found = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        return (onboard(found, "Band") as HuaweiOnboardOutcome.Succeeded).device.id
    }

    @Test
    fun `songs the watch plays and has room for are sent, one of another kind or past its count none`() = runTest {
        val id = paired()
        // The Band 11's abilities, with a music store of its own.
        store.putCapabilities(id, HuaweiCapabilities(Band11.COMMANDS + (0x25 to setOf(0x02, 0x04)), Band11.EXPAND, Band11.FILE_BITS), Band11.SOFTWARE)
        assertTrue(service.available(id))

        assertEquals(HuaweiMusicSend.NOT_SUPPORTED, service.send(id, listOf(song("a.mp3"), song("b.flac"))))
        assertEquals(HuaweiMusicSend.FULL, service.send(id, listOf(song("a.mp3"), song("b.mp3"))))
        assertTrue(uploads.infos.isEmpty())
        assertEquals(HuaweiMusicSend.SENT, service.send(id, listOf(song("a.mp3"))))
        assertEquals(listOf("a.mp3"), uploads.files.keys.toList())
    }

    @Test
    fun `a band that only works the phone's player takes no songs`() = runTest {
        assertFalse(service.available(paired()))
    }
}
