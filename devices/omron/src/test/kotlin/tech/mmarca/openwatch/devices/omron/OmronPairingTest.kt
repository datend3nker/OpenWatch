package tech.mmarca.openwatch.devices.omron

import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.lostKeySeal
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.DevicePairingResult
import tech.mmarca.openwatch.devices.core.PairingFailure
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.devices.core.ble.GattLinkException
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** A monitor from the add flow to its registry row, over the simulated monitor: found, paired while it says it is pairing, its key kept sealed. */
class OmronPairingTest {

    private val registry = FakeDeviceRegistry()
    private val state = FakeDeviceStateRepository()
    private val store = OmronStore(state, testSeal())
    private val radio = FakeOmronRadio()
    private val pairing = FakeWatchPairing()
    private val now = LocalDateTime.of(2026, 12, 13, 21, 45, 7)
    private val watch = OmronReadingWatch(registry, store, FakeOmronReadingScan()) {}
    private val family = OmronDeviceFamily(registry, state, store, radio, pairing, watch, { now }, { ZoneId.of("Europe/Madrid") })
    private val model = OmronModel.HEM_7188T1

    private fun scanned(
        name: String? = "X2+ Connect_D3C769F41B21",
        manufacturerData: Map<Int, String> = mapOf(OmronGatt.COMPANY_ID to PAIRING),
    ) = BleDiscoveredDevice(
        address = ADDRESS,
        name = name,
        rssi = -56,
        suggestedCapabilities = emptySet(),
        advertisedServiceUuids = setOf(OmronGatt.SERVICE),
        manufacturerData = manufacturerData,
    )

    @Test
    fun `a monitor is claimed by its name and Omron's manufacturer data, and found by Omron's service`() {
        assertEquals(OmronFamily.BLOOD_PRESSURE_MONITOR, family.claim(scanned()))
        assertEquals(OmronFamily.BLOOD_PRESSURE_MONITOR, family.claim(scanned(manufacturerData = mapOf(OmronGatt.COMPANY_ID to IDLE))))
        assertNull(family.claim(scanned(name = "BLEsmart_0000")))
        assertNull(family.claim(scanned(name = null)))
        // A beacon under another company's id is not the monitor speaking.
        assertNull(family.claim(scanned(manufacturerData = mapOf(0x004C to "0215"))))
        assertEquals(setOf(OmronGatt.SERVICE), family.scanServiceUuids)
    }

    @Test
    fun `a monitor that says it is pairing is paired, and its key is kept sealed`() = runTest {
        val result = family.pair(scanned(), "Cuff")

        val cuff = registry.devices.single()
        assertEquals(DevicePairingResult.Paired(cuff.id), result)
        assertEquals(OmronFamily.BLOOD_PRESSURE_MONITOR, cuff.kind)
        assertEquals(OmronFamily.INTEGRATION, cuff.integration)
        assertEquals("Cuff", cuff.displayName)
        assertEquals(listOf(ADDRESS to RadioLeaseOwner.SYNC), radio.links)
        // The monitor kept the key the phone keeps, and the phone keeps it sealed.
        assertArrayEquals(radio.monitor.keptKey, store.key(cuff.id))
        assertTrue(state.values.getValue(cuff.id).getValue("omron.key").startsWith("v1:"))
        assertEquals(model, store.model(cuff.id))
        // Its clock was set. A bond made elsewhere was dropped, and none was asked for: the monitor wants a plain link.
        assertEquals(now, OmronClock.time(radio.monitor.memory.copyOfRange(model.settingsAddress + model.clockOffset, 0x4C)))
        assertEquals(listOf("removeBond:$ADDRESS"), pairing.calls)
    }

    @Test
    fun `what the monitor held when it was paired is the baseline, the newest of it by number`() = runTest {
        radio.monitor.store(3, slot(number = 0xFFFF))
        radio.monitor.store(4, slot(number = 1))
        radio.monitor.store(5, slot(number = 0xFFFE))

        family.pair(scanned(), "Cuff")

        val cuff = registry.devices.single()
        assertTrue(store.isBaselined(cuff.id))
        // The numbers wrapped: 1 came after 0xFFFF.
        assertEquals(1, store.lastNumber(cuff.id))
        // And it is kept as found, newest first, none of it to import.
        assertEquals(listOf(1, 0xFFFF, 0xFFFE), store.readings(cuff.id).map { it.record?.number })
        assertTrue(store.readings(cuff.id).all { it.state == OmronReading.State.BEFORE_PAIRING })
    }

    @Test
    fun `an empty monitor is baselined with no last reading`() = runTest {
        family.pair(scanned(), "Cuff")

        val cuff = registry.devices.single()
        assertTrue(store.isBaselined(cuff.id))
        assertNull(store.lastNumber(cuff.id))
    }

    @Test
    fun `a monitor never used is paired with nothing before it`() = runTest {
        radio.monitor.writtenSlots = 0

        family.pair(scanned(), "Cuff")

        val cuff = registry.devices.single()
        assertTrue(store.isBaselined(cuff.id))
        assertNull(store.lastNumber(cuff.id))
        assertTrue(store.readings(cuff.id).isEmpty())
    }

    @Test
    fun `a memory that cannot be read at pairing costs the baseline, not the pairing`() = runTest {
        radio.monitor.endSessionOnReadAt = model.recordsAddress

        val result = family.pair(scanned(), "Cuff")

        val cuff = registry.devices.single()
        assertEquals(DevicePairingResult.Paired(cuff.id), result)
        assertFalse(store.isBaselined(cuff.id))
        assertArrayEquals(radio.monitor.keptKey, store.key(cuff.id))
    }

    @Test
    fun `a monitor that does not say it is pairing is not dialled`() = runTest {
        val idle = family.pair(scanned(manufacturerData = mapOf(OmronGatt.COMPANY_ID to IDLE)), "Cuff")

        assertEquals(DevicePairingResult.Failed(PairingFailure.NOT_IN_PAIRING_MODE), idle)
        assertTrue(radio.links.isEmpty())
        assertTrue(registry.devices.isEmpty())
    }

    @Test
    fun `a monitor that left its pairing mode before the request refuses, and nothing is kept`() = runTest {
        radio.monitor.pairingMode = false

        val result = family.pair(scanned(), "Cuff")

        assertEquals(DevicePairingResult.Failed(PairingFailure.NOT_IN_PAIRING_MODE), result)
        assertTrue(registry.devices.isEmpty())
        assertTrue(state.values.isEmpty())
    }

    @Test
    fun `a pairing whose close the monitor does not accept registers nothing`() = runTest {
        radio.monitor.closeCode = 2

        val result = family.pair(scanned(), "Cuff")

        assertEquals(DevicePairingResult.Failed(PairingFailure.UNREACHABLE), result)
        assertTrue(registry.devices.isEmpty())
        assertNull(radio.monitor.keptKey)
    }

    @Test
    fun `a monitor that cannot be reached registers nothing`() = runTest {
        radio.failure = GattLinkException("Could not connect")

        assertEquals(DevicePairingResult.Failed(PairingFailure.UNREACHABLE), family.pair(scanned(), "Cuff"))
        assertTrue(registry.devices.isEmpty())
    }

    @Test
    fun `pairing a monitor again replaces its key`() = runTest {
        family.pair(scanned(), "Cuff")
        val first = store.key(registry.devices.single().id)

        family.pair(scanned(), "Cuff")

        val cuff = registry.devices.single()
        assertFalse(first.contentEquals(store.key(cuff.id)))
        assertArrayEquals(radio.monitor.keptKey, store.key(cuff.id))
    }

    @Test
    fun `a key sealed under a Keystore key the phone lost reads as none`() = runTest {
        family.pair(scanned(), "Cuff")
        val cuff = registry.devices.single()

        assertNull(OmronStore(state, lostKeySeal()).key(cuff.id))
    }

    @Test
    fun `forgetting a monitor drops what was kept for it and a bond, had there been one`() = runTest {
        family.pair(scanned(), "Cuff")
        val cuff = registry.devices.single()

        family.forget(cuff, deleteHistory = false)

        assertTrue(state.keys(cuff.id).isEmpty())
        assertEquals(listOf("removeBond:$ADDRESS", "removeBond:$ADDRESS"), pairing.calls)
    }

    private companion object {
        const val ADDRESS = "D3:C7:69:F4:1B:21"

        /** The X2+ Connect's manufacturer data with `-P-` on its display, and without. */
        const val PAIRING = "080c0800f10002000003"
        const val IDLE = "08040800f10002000003"
    }
}
