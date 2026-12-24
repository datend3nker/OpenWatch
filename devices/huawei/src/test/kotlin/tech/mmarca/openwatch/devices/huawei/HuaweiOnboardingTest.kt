package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** A band added through the add-a-watch flow, against the simulated Band 11. */
class HuaweiOnboardingTest {

    private val registry = FakeDeviceRegistry()
    private val state = FakeDeviceStateRepository()
    private val store = HuaweiStore(state, testSeal())
    private val radio = FakeHuaweiRadio()
    private val pairing = FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED }
    private val clock = Instant.parse("2026-12-18T16:00:00Z")
    private val onboard = OnboardHuaweiWatchUseCase(
        registry, store, HuaweiSessions(radio, store, HuaweiHeldLinks()), radio, pairing, { clock }, { ZoneId.of("Europe/Madrid") }, "Pixel 6 Pro",
    )
    private val band = BleDiscoveredDevice(
        address = "64:79:24:8A:A3:F7",
        name = "HUAWEI Band 11-3F7",
        rssi = null,
        suggestedCapabilities = emptySet(),
        classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE),
    )

    @Test
    fun `a bonded band is paired over its serial channel, registered as a watch, and asked what it can do`() = runTest {
        val steps = mutableListOf<HuaweiOnboardStep>()

        val outcome = onboard(band, "My band", onStep = { steps += it }) as HuaweiOnboardOutcome.Succeeded

        val device = outcome.device
        assertEquals(HuaweiWatches.INTEGRATION, device.integration)
        assertEquals(BleDeviceKind.WATCH, device.kind)
        assertEquals("My band", device.displayName)
        assertEquals(87, registry.devices.single().batteryPercent)
        assertTrue(outcome.associated)
        assertEquals(listOf("bond:${band.address}", "associate:${band.address}"), pairing.calls)
        assertEquals(HuaweiOnboardStep.entries, steps.distinct())
        val identity = store.identity(device.id)!!
        assertEquals("Pixel 6 Pro", identity.model)
        assertArrayEquals(radio.tokens.getValue(identity.androidId), store.key(device.id))
        assertTrue(store.isClassic(device.id))
        assertEquals("CDY-B19", store.bandInfo(device.id)!!.name)
        assertTrue(store.capabilities(device.id).supports(0x17, 0x08))
        assertTrue(store.capabilities(device.id).expands(143))
        assertEquals(Band11.SOFTWARE, store.capabilitiesSoftware(device.id))
        // The clock was set to the phone's, in its zone (an hour east of UTC in December).
        val time = radio.sessions.single().first.received.first { it.isOf(0x01, 0x05) }.tlv()
        assertEquals(clock.epochSecond, time.long(0x01))
        assertEquals(listOf<Byte>(1, 0), time.bytes(0x02)!!.toList())
    }

    @Test
    fun `a band found only over BLE is paired over its GATT service, with no bond`() = runTest {
        radio.serialChannel = false

        val outcome = onboard(band.copy(classicServiceUuids = emptySet()), "Band") as HuaweiOnboardOutcome.Succeeded

        assertFalse(store.isClassic(outcome.device.id))
        assertFalse(radio.sessions.single().second)
        assertEquals(listOf("associate:${band.address}"), pairing.calls)
    }

    @Test
    fun `a band found by a Classic inquiry, not bonded yet, is bonded and paired over Classic`() = runTest {
        radio.serialChannel = false

        val outcome = onboard(band.copy(classicServiceUuids = emptySet(), foundOverClassic = true), "Band") as HuaweiOnboardOutcome.Succeeded

        assertTrue(store.isClassic(outcome.device.id))
        assertEquals("bond:${band.address}", pairing.calls.first())
        assertTrue(radio.sessions.last().second)
    }

    @Test
    fun `a band added again keeps the name the phone gave itself`() = runTest {
        val first = onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded
        val id = store.identity(first.device.id)!!.androidId

        val second = onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded

        assertEquals(first.device.id, second.device.id)
        assertEquals(id, store.identity(second.device.id)!!.androidId)
        assertEquals(setOf(id), radio.tokens.keys)
    }

    @Test
    fun `a Huawei ID named at pairing is kept for the band and told to it at every session`() = runTest {
        val outcome = onboard(band, "Band", account = "12345678901234567") as HuaweiOnboardOutcome.Succeeded

        assertEquals("12345678901234567", store.account(outcome.device.id))
        assertEquals(listOf("12345678901234567"), radio.sessions.single().first.accountsTold())

        HuaweiSessions(radio, store, HuaweiHeldLinks()).open(outcome.device, "test") { }

        assertEquals(listOf("12345678901234567"), radio.sessions.last().first.accountsTold())
    }

    @Test
    fun `a band paired again in place keeps its row, its Huawei ID and what was kept for it`() = runTest {
        val first = onboard(band, "Band", account = "12345678901234567") as HuaweiOnboardOutcome.Succeeded
        val id = first.device.id
        // As after the band was paired with another app: it refused the key, and a sync had stopped somewhere.
        store.putRefused(id, true)
        store.putSleepCursor(id, 1_234)

        val again = onboard.again(registry.devices.single()) as HuaweiOnboardOutcome.Succeeded

        assertEquals(id, again.device.id)
        assertFalse(store.isRefused(id))
        assertEquals("12345678901234567", store.account(id))
        assertEquals(listOf("12345678901234567"), radio.sessions.last().first.accountsTold())
        assertEquals(1_234L, store.sleepCursor(id))
        assertEquals(1, registry.devices.size)
    }

    @Test
    fun `a band added again with the Huawei ID field left empty keeps the one named before`() = runTest {
        val first = onboard(band, "Band", account = "12345678901234567") as HuaweiOnboardOutcome.Succeeded

        onboard(band, "Band")

        assertEquals("12345678901234567", store.account(first.device.id))
        assertEquals(listOf("12345678901234567"), radio.sessions.last().first.accountsTold())
    }

    @Test
    fun `a band paired with no Huawei ID is told none`() = runTest {
        val outcome = onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded

        assertNull(store.account(outcome.device.id))
        assertEquals(0, radio.sessions.single().first.received.single { it.isOf(0x1A, 0x05) }.tlv().byte(0x01))
    }

    private fun FakeHuaweiBand.accountsTold() = received.filter { it.isOf(0x1A, 0x05) }.map { it.tlv().string(0x01) }

    @Test
    fun `a band that pairs without the association is added, and the list says so`() = runTest {
        pairing.associateResult = false

        val outcome = onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded

        assertFalse(outcome.associated)
        assertNotNull(store.key(outcome.device.id))
    }

    @Test
    fun `nothing is added when Android's pairing, the band or the radio says no`() = runTest {
        pairing.bondResult = WatchBondResult.REFUSED
        assertEquals(HuaweiOnboardFailure.BOND_REFUSED, (onboard(band, "Band") as HuaweiOnboardOutcome.Failed).reason)

        pairing.bondResult = WatchBondResult.ALREADY_BONDED
        radio.unreachable = true
        assertEquals(HuaweiOnboardFailure.UNREACHABLE, (onboard(band, "Band") as HuaweiOnboardOutcome.Failed).reason)

        radio.unreachable = false
        // An exception of the platform's that nothing mapped ends the pairing, never the scope that runs it.
        radio.failure = java.io.IOException("read failed, socket might closed or timeout, read ret: -1")
        assertEquals(HuaweiOnboardFailure.UNREACHABLE, (onboard(band, "Band") as HuaweiOnboardOutcome.Failed).reason)

        radio.failure = null
        radio.configure = { it.hiChainError = 0x3004 }
        assertEquals(HuaweiOnboardFailure.REFUSED, (onboard(band, "Band") as HuaweiOnboardOutcome.Failed).reason)

        radio.configure = { it.status = 4 }
        assertEquals(HuaweiOnboardFailure.BUSY, (onboard(band, "Band") as HuaweiOnboardOutcome.Failed).reason)

        assertTrue(registry.devices.isEmpty())
        assertFalse(pairing.calls.any { it.startsWith("associate") })
    }
}
