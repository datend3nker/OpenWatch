package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** The link held open to a band: answered while it lasts, used by a sync, dialled again when it drops. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiLinkHubTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private var clockMillis = 0L
    private val held = HuaweiHeldLinks { clockMillis }
    private val sessions = HuaweiSessions(radio, store, held)

    private suspend fun paired(): BleSensorDevice {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val band = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        return (onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded).device
    }

    private fun TestScope.hub(): HuaweiLinkHub {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatcherProvider {
            override val main = dispatcher
            override val mainImmediate = dispatcher
            override val io = dispatcher
            override val default = dispatcher
        }
        return HuaweiLinkHub(registry, store, sessions, held, HuaweiBandResponder(registry, store, held, emptySet()), HuaweiBandCheckIn(store, registry), backgroundScope, dispatchers)
    }

    @Test
    fun `a band added is held, answered and used by a sync, and dialled again after it drops`() = runTest {
        val device = paired()
        val hub = hub()

        hub.start()
        runCurrent()

        val band = radio.sessions.last().first
        assertNotNull(held.linkFor(device.id))
        assertEquals(mapOf(device.id to true), held.connected.value)

        // The band asks about the phone and says its battery changed: both are answered.
        band.push(0x01, 0x10, huaweiTlv { empty(0x02); empty(0x08); empty(0x11) })
        band.push(0x01, 0x27, huaweiTlv { byte(0x01, 64); byte(0x03, 1) })
        runCurrent()
        val answer = band.received.last { it.isOf(0x01, 0x10) }.tlv()
        assertEquals("14", answer.string(0x08))
        assertEquals(0, answer.bytes(0x02)!!.size)
        assertEquals(64, registry.devices.single().batteryPercent)
        assertEquals(true, store.charging(device.id))

        // With the experiment on, the same question is answered as a Huawei phone's.
        store.putAsHuaweiPhone(device.id, true)
        band.push(0x01, 0x10, huaweiTlv { empty(0x02); empty(0x08); empty(0x10); empty(0x11) })
        runCurrent()
        val asHuawei = band.received.last { it.isOf(0x01, 0x10) }.tlv()
        assertEquals("HUAWEI", asHuawei.string(0x02))
        assertEquals(27, asHuawei.byte(0x10))
        assertEquals("14", asHuawei.string(0x08))

        // A sync while the link is held uses it: no second dial.
        val dials = radio.sessions.size
        sessions.open(device, "sync") { link -> HuaweiDeviceConfig(link).battery() }
        assertEquals(dials, radio.sessions.size)

        val mark = HuaweiLog.mark()
        band.drop()
        runCurrent()
        assertNull(held.linkFor(device.id))
        // The capture says why the held session ended: the band dropped the link, not the radio taken.
        assertTrue(HuaweiLog.lines(since = mark).any { it.endsWith("held link ended: the band dropped the link") })
        advanceTimeBy(31_000)
        runCurrent()
        assertEquals(dials + 1, radio.sessions.size)
        assertNotNull(held.linkFor(device.id))
    }

    @Test
    fun `a held session that yields the radio to another task is dialled again soon, not on the failed-dial backoff`() = runTest {
        val device = paired()
        val hub = hub()
        hub.start()
        runCurrent()
        assertNotNull(held.linkFor(device.id))
        val mark = HuaweiLog.mark()

        // Each time the held link gives up the radio to another part of the app, the band is still
        // there, so it is dialled again within one short pause — the backoff never grows.
        var dials = radio.sessions.size
        repeat(3) {
            radio.yieldHeldLink()
            runCurrent()
            assertNull(held.linkFor(device.id))
            assertTrue(HuaweiLog.lines(since = mark).any { it.endsWith("held link ended: the radio was busy or taken by another task") })
            advanceTimeBy(31_000)
            runCurrent()
            assertEquals(dials + 1, radio.sessions.size)
            assertNotNull(held.linkFor(device.id))
            dials = radio.sessions.size
        }
    }

    @Test
    fun `a session the band revoked is let go, and the band dialled again at once for what needs it`() = runTest {
        val device = paired()
        val hub = hub()
        hub.start()
        runCurrent()
        val first = held.linkFor(device.id)!!
        val dials = radio.sessions.size

        // Within its first seconds a session is used as it is.
        assertEquals(87, sessions.open(device, "sync") { link -> HuaweiDeviceConfig(link).battery().percent })
        assertEquals(dials, radio.sessions.size)

        // Later the band has revoked it: the battery asked first is refused, the link let go.
        clockMillis = 20_000
        radio.sessions.last().first.revoked = true
        val mark = HuaweiLog.mark()
        val battery = sessions.open(device, "sync") { link ->
            assertTrue(link !== first)
            HuaweiDeviceConfig(link).battery().percent
        }

        assertEquals(87, battery)
        assertTrue(first.isRevoked)
        assertEquals(dials + 1, radio.sessions.size)
        assertNotNull(held.linkFor(device.id))
        // The capture tells this end apart from a drop: the session was retired, dialled again.
        assertTrue(HuaweiLog.lines(since = mark).any { it.endsWith("held link ended: the session was retired, dialling again") })
    }

    @Test
    fun `the band's feature-file check is answered up to date, and a refusal of its own is not answered`() = runTest {
        paired()
        hub().start()
        runCurrent()
        val band = radio.sessions.last().first

        band.push(0x37, 0x01, HuaweiDataSync.config("featureManager", "hw.unitedevice.configManager", listOf(HuaweiDataSyncConfig(900_100_007, 2))))
        band.push(0x25, 0x03, huaweiTlv { int(0x7F, HuaweiLink.REVOKED) })
        runCurrent()

        val answer = band.received.single { it.isOf(0x37, 0x01) }.tlv()
        assertEquals("featureManager", answer.string(0x02))
        assertEquals("00", HuaweiDataSync.configs(answer).single().data?.toString(Charsets.US_ASCII))
        assertTrue(band.received.none { it.isOf(0x25, 0x03) })
    }

    @Test
    fun `the band's OTA device request is answered idle`() = runTest {
        paired()
        hub().start()
        runCurrent()
        val band = radio.sessions.last().first

        // The band asks (in plain) whether a firmware update is under way.
        band.push(HuaweiOta.SERVICE, HuaweiOta.DEVICE_REQUEST, huaweiTlv { int(0x7F, 1) }, sealed = false)
        runCurrent()

        assertEquals(100_000, band.received.single { it.isOf(HuaweiOta.SERVICE, HuaweiOta.DEVICE_REQUEST) }.tlv().int(0x7F))
    }

    @Test
    fun `the band's request to the vendor's cloud is answered on the phone`() = runTest {
        paired()
        hub().start()
        runCurrent()
        val band = radio.sessions.last().first

        band.push(
            0x37,
            0x02,
            huaweiTlv {
                string(0x01, "hw.wearable.httpProxy")
                string(0x02, "hw.unitedevice.httpProxy")
                int(0x03, 800_100_011)
                byte(0x04, 0)
                child(0x05) {
                    long(0x01, 10_001)
                    string(0x02, "/healthAlgorithm/v1/algorithm/algorithmParams?type=600001")
                }
            },
        )
        runCurrent()

        val answer = band.received.single { it.isOf(0x37, 0x02) }.tlv()
        assertEquals(800_100_012, answer.int(0x03))
        assertEquals(10_001L, HuaweiTlv.parse(answer.bytes(0x05)!!).long(0x01))
    }

    @Test
    fun `a band that refuses its key is dialled again, and no more once it refused it three times in a row`() = runTest {
        val device = paired()
        radio.tokens.clear()
        val hub = hub()

        hub.start()
        runCurrent()
        assertFalse(store.isRefused(device.id))
        advanceTimeBy(600_000)
        runCurrent()

        assertTrue(store.isRefused(device.id))
        assertEquals(3, store.keyRefusals(device.id))
        val dials = radio.sessions.size
        advanceTimeBy(600_000)
        runCurrent()
        assertEquals(dials, radio.sessions.size)
        assertNull(held.linkFor(device.id))
    }

    @Test
    fun `a band switched off or removed is let go`() = runTest {
        val device = paired()
        val hub = hub()
        hub.start()
        runCurrent()
        assertNotNull(held.linkFor(device.id))

        registry.removeDevice(device.id)
        runCurrent()

        assertNull(held.linkFor(device.id))
    }
}
