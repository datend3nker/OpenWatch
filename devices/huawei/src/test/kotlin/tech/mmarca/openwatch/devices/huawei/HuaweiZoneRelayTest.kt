package tech.mmarca.openwatch.devices.huawei

import io.mockk.coEvery
import io.mockk.mockk
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.BodyProfileRepository
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/** OpenWatch's zones told to a band with the track ability, over a held link to the simulated Band 11. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiZoneRelayTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private var profile = BodyProfile(birthYear = 1990, maxHeartRateBpm = 190, restingHeartRateBpm = 60)
    private val relay = HuaweiZoneRelay(
        store,
        // Nothing in Health Connect: the profile decides.
        mockk<HealthConnectReads> {
            coEvery { readMaxHeartRate(any(), any()) } returns null
            coEvery { forEachSyncRecordPage(any(), any(), any(), any()) } returns Unit
        },
        object : BodyProfileRepository {
            override fun declared() = profile
            override suspend fun resolve() = profile
        },
        { Instant.parse("2026-12-20T10:00:00Z") },
        { ZoneId.of("UTC") },
    )

    /** What the band's health app was sent over P2P, as the sub-messages' bodies. */
    private val sent = mutableListOf<HuaweiTlv>()

    private suspend fun TestScope.holdBand() {
        radio.configure = { band ->
            band.commands[HuaweiP2P.SERVICE to HuaweiP2P.COMMAND] = { asked ->
                val message = HuaweiP2P.parse(asked)!!
                if (message.destination == HuaweiHeartRateZones.TRACK_PACKAGE) {
                    when (message.command) {
                        HuaweiP2P.PING -> band.push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, ack(message, HuaweiP2P.LISTENING))
                        HuaweiP2P.DATA -> {
                            val data = message.data!!
                            assertEquals(data.size, ByteBuffer.wrap(data, 8, 4).order(ByteOrder.LITTLE_ENDIAN).int)
                            sent += HuaweiTlv.parse(data.copyOfRange(36, data.size))
                        }
                    }
                }
                null
            }
        }
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val found = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(found, "Band") as HuaweiOnboardOutcome.Succeeded).device
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(relay))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
    }

    private fun ack(message: HuaweiP2PMessage, code: Int) = huaweiTlv {
        byte(0x01, HuaweiP2P.ACK)
        short(0x02, message.sequence)
        string(0x03, message.destination)
        string(0x04, message.source)
        int(0x08, code)
    }

    @Test
    fun `a band with a resting rate known is told OpenWatch's zones of the heart rate reserve`() = runTest {
        holdBand()

        val zones = sent.single()
        // 60 + share x (190 - 60): 0, 30, 40, 60 and 90 percent of the reserve, rounded up.
        assertEquals(listOf(60, 99, 112, 138, 177), (0x0D..0x11).map { zones.byte(it) })
        assertEquals(60, zones.byte(0x0C))
        assertEquals(1, zones.byte(0x0A))
        assertEquals(190, zones.byte(0x07))
    }

    @Test
    fun `with no resting rate, the zones are shares of the maximum, zone 1 from 1 bpm`() = runTest {
        profile = BodyProfile(birthYear = 1990, maxHeartRateBpm = 190)
        holdBand()

        val zones = sent.single()
        // 57, 64, 77 and 96 percent of 190, rounded up.
        assertEquals(listOf(1, 109, 122, 147, 183), (0x02..0x06).map { zones.byte(it) })
        assertEquals(0, zones.byte(0x0A))
        // The reserve's slots carry the vendor's defaults, a resting 60 among them: never chosen, the method being the maximum's.
        assertEquals(60, zones.byte(0x0C))
    }
}
