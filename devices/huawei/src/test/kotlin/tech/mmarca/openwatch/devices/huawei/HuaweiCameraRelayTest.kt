package tech.mmarca.openwatch.devices.huawei

import io.mockk.mockk
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** The band's camera app as a remote shutter: offered, its asks answered and passed on, the screen's state told. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiCameraRelayTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val relay = HuaweiCameraRelay(mockk(relaxed = true), registry, store, held, sdk = 34)

    @Test
    fun `the band is offered the camera, its shutter passed on, and told when the screen opens and goes`() = runTest {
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
        val events = mutableListOf<HuaweiCameraEvent>()
        backgroundScope.launch { relay.events.collect { events += it } }
        runCurrent()
        val band = radio.sessions.last().first

        relay.screenOpen(true)
        band.push(HuaweiCameraRemote.SERVICE, HuaweiCameraRemote.STATUS, huaweiTlv { byte(0x01, 2) })
        runCurrent()
        relay.screenOpen(false)

        val setups = band.received.filter { it.isOf(0x01, 0x2A) }.map { it.tlv().byte(0x01) }
        assertEquals(listOf(0, 1, 2), setups)
        assertEquals(0x186A0, band.received.last { it.isOf(0x01, 0x29) }.tlv().int(0x7F))
        assertEquals(listOf(HuaweiCameraEvent.SHOOT), events)
    }
}
