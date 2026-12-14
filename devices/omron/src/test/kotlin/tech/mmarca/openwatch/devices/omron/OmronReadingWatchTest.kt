package tech.mmarca.openwatch.devices.omron

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import io.mockk.coEvery
import io.mockk.mockk
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.FakeHealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.ble.GattLinkException
import tech.mmarca.openwatch.devices.core.measure.DeviceMeasurementSink
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * A reading the monitor takes starts its sync: what the phone's chip is asked to listen for
 * from the pairing on, what a moved count sets off, and what each end of the sync leaves
 * listened for. Over the simulated monitor, with the real pairing and sync.
 */
class OmronReadingWatchTest {

    private val registry = FakeDeviceRegistry()
    private val state = FakeDeviceStateRepository()
    private val store = OmronStore(state, testSeal())
    private val radio = FakeOmronRadio()
    private val monitor get() = radio.monitor
    private val records = FakeHealthRecordStore()
    private val granted = setOf(BloodPressureRecord::class, HeartRateRecord::class).map { HealthPermission.getWritePermission(it) }.toSet()
    private val reads = mockk<HealthConnectReads> { coEvery { grantedPermissions() } returns granted }
    private val zone = ZoneId.of("Europe/Madrid")
    private val pairedAt = LocalDateTime.of(2026, 12, 13, 21, 45, 7)
    private val phoneNow = Instant.parse("2026-12-14T07:00:30Z")

    private val scan = FakeOmronReadingScan()

    /** The monitors given a sync of their own, in order. */
    private val announced = mutableListOf<String>()
    private val watch = OmronReadingWatch(registry, store, scan) { announced += it }
    private val sink = DeviceMeasurementSink(registry, state, records, reads, mapOf(OmronFamily.FAMILY_ID to OmronMeasurementRecords())) { phoneNow }
    private val family = OmronDeviceFamily(registry, state, store, radio, FakeWatchPairing(), watch, { pairedAt }, { zone })
    private val sync = OmronSyncService(registry, store, radio, sink, watch, { phoneNow }, { zone })

    /** A monitor holding readings 1 and 2, paired while it advertises the count 2, as the X2+ Connect was. */
    private suspend fun paired(): BleSensorDevice {
        monitor.store(0, slot(number = 1))
        monitor.store(1, slot(number = 2))
        family.pair(
            BleDiscoveredDevice(
                address = ADDRESS,
                name = "X2+ Connect_D3C769F41B21",
                rssi = -56,
                suggestedCapabilities = emptySet(),
                manufacturerData = mapOf(OmronGatt.COMPANY_ID to "080c0800f10002000003"),
            ),
            "Cuff",
        )
        val at = OmronModel.HEM_7188T1.settingsAddress + OmronModel.HEM_7188T1.clockOffset
        OmronClock.stamped(monitor.memory.copyOfRange(at, at + OmronClock.SIZE), LocalDateTime.ofInstant(phoneNow, zone))!!
            .copyInto(monitor.memory, at)
        return registry.devices.single()
    }

    /** The monitor takes the reading numbered [number], this morning. */
    private fun takeReading(number: Int) = monitor.store(number - 1, slot(number = number, day = 14, hour = 7, minute = 30))

    /** The monitor's advertisement with [counter], as the X2+ Connect sends it once paired. */
    private fun advertisement(counter: Int) = "08000a00f100" + counter.toByte().toHexString() + "000003"

    private fun hears(counter: Int) = scan.passes(ADDRESS, advertisement(counter))

    private fun heard(counter: Int) = listOf(OmronHeard(ADDRESS, advertisement(counter).hexToByteArray()))

    @Test
    fun `a paired monitor is listened for, for any count but the one it showed`() = runTest {
        paired()

        assertFalse(hears(2))
        assertTrue(hears(3))
        assertTrue(hears(4))
        assertTrue(scan.keptUp)
    }

    @Test
    fun `a reading starts one sync, and once read the next reading is listened for`() = runTest {
        val cuff = paired()
        takeReading(3)

        watch.onHeard(heard(3))

        assertEquals(listOf(cuff.id), announced)
        // The monitor goes on saying so until it is read: that wakes nothing and asks for nothing.
        assertFalse(hears(3))
        val starts = scan.starts
        watch.onHeard(heard(3))
        assertEquals(1, announced.size)
        assertEquals(starts, scan.starts)

        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 1)), sync.sync(cuff))
        assertFalse(hears(3))
        assertTrue(hears(4))
    }

    @Test
    fun `a sync nobody started for a reading accounts for it too`() = runTest {
        val cuff = paired()
        takeReading(3)

        sync.sync(cuff)

        assertFalse(hears(3))
        assertTrue(hears(4))
        assertTrue(announced.isEmpty())
    }

    @Test
    fun `a sync that fails leaves the reading to be heard again at the next pass`() = runTest {
        val cuff = paired()
        takeReading(3)
        watch.onHeard(heard(3))
        radio.failure = GattLinkException("Could not connect")

        sync.sync(cuff)

        // Not at once: a monitor out of reach would be dialled for every advertisement.
        assertFalse(hears(3))
        watch.listen()
        assertTrue(hears(3))
        radio.failure = null
        watch.onHeard(heard(3))
        assertEquals(listOf(cuff.id, cuff.id), announced)
        sync.sync(cuff)
        assertFalse(hears(3))
        assertEquals(1, records.inserts.size)
    }

    @Test
    fun `a count that moved with no reading behind it costs one sync and no more`() = runTest {
        val cuff = paired()

        watch.onHeard(heard(9))
        sync.sync(cuff)

        assertFalse(hears(9))
        assertTrue(hears(10))
        assertEquals(1, announced.size)
    }

    @Test
    fun `a monitor whose count is not its newest reading's number costs a second sync and no third`() = runTest {
        val cuff = paired()
        takeReading(3)

        watch.onHeard(heard(9))
        sync.sync(cuff)
        // The reading was number 3, and the monitor still says 9: heard once more, read once more.
        assertTrue(hears(9))
        watch.onHeard(heard(9))
        sync.sync(cuff)

        assertFalse(hears(9))
        assertEquals(2, announced.size)
        assertEquals(1, records.inserts.size)
    }

    @Test
    fun `a monitor whose automatic sync is switched off is not listened for until it is on again`() = runTest {
        val cuff = paired()
        assertTrue(watch.isAutomatic(cuff.id))

        watch.setAutomatic(cuff.id, false)

        assertTrue(scan.filters.isEmpty())
        assertFalse(scan.keptUp)
        // The button still reads it, and that does not switch the listening back on.
        takeReading(3)
        sync.sync(cuff)
        assertTrue(scan.filters.isEmpty())

        watch.setAutomatic(cuff.id, true)
        assertFalse(hears(3))
        assertTrue(hears(4))
    }

    @Test
    fun `a monitor that refuses its key is no longer listened for`() = runTest {
        val cuff = paired()
        monitor.keptKey = ByteArray(16) { 7 }
        takeReading(3)
        watch.onHeard(heard(3))

        sync.sync(cuff)
        watch.listen()

        assertTrue(scan.filters.isEmpty())
        assertFalse(scan.keptUp)
    }

    @Test
    fun `a monitor switched off is dropped the next time it is heard, and one removed at once`() = runTest {
        val cuff = paired()
        registry.updateDevice(cuff.id, null, null, null, false, null, null, null)

        watch.onHeard(heard(3))

        assertTrue(announced.isEmpty())
        assertTrue(scan.filters.isEmpty())

        registry.updateDevice(cuff.id, null, null, null, true, null, null, null)
        watch.listen()
        assertTrue(hears(3))
        registry.removeDevice(cuff.id)
        family.forget(cuff, deleteHistory = false)
        assertTrue(scan.filters.isEmpty())
        assertFalse(scan.keptUp)
    }

    private companion object {
        const val ADDRESS = "D3:C7:69:F4:1B:21"
    }
}
