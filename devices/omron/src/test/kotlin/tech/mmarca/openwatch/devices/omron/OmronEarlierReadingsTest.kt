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
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.FakeHealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.measure.DeviceMeasurementSink
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * What a monitor held when it was added reaches Health Connect only when asked for: the
 * readings it dated, once, under the ids a sync gives; the ones it took before its clock was
 * set never. Over the simulated monitor, the real pairing and sync, and the real sink.
 */
class OmronEarlierReadingsTest {

    private val registry = FakeDeviceRegistry()
    private val state = FakeDeviceStateRepository()
    private val store = OmronStore(state, testSeal())
    private val radio = FakeOmronRadio()
    private val monitor get() = radio.monitor
    private val records = FakeHealthRecordStore()
    private var granted = setOf(BloodPressureRecord::class, HeartRateRecord::class).map { HealthPermission.getWritePermission(it) }.toSet()
    private val reads = mockk<HealthConnectReads> { coEvery { grantedPermissions() } answers { granted } }
    private val zone = ZoneId.of("Europe/Madrid")
    private val pairedAt = LocalDateTime.of(2026, 12, 13, 21, 45, 7)
    private val phoneNow = Instant.parse("2026-12-14T07:00:30Z")

    private val watch = OmronReadingWatch(registry, store, FakeOmronReadingScan()) {}
    private val sink = DeviceMeasurementSink(registry, state, records, reads, mapOf(OmronFamily.FAMILY_ID to OmronMeasurementRecords())) { phoneNow }
    private val family = OmronDeviceFamily(registry, state, store, radio, FakeWatchPairing(), watch, { pairedAt }, { zone })
    private val sync = OmronSyncService(registry, store, radio, sink, watch, { phoneNow }, { zone })
    private val earlier = OmronEarlierReadings(store, sink)

    /**
     * A monitor added while it holds three readings: one from before its clock was ever set,
     * stamped as an X2+ Connect stamps those (a date of its own and 63 for the seconds), and
     * two it dated, on the 10th and the 12th.
     */
    private suspend fun pairedWithHistory(): BleSensorDevice {
        monitor.store(0, slot(number = 1, year = 2024, month = 1, day = 1, hour = 0, minute = 0).also { it[6] = (it[6].toInt() or 0x3F).toByte() })
        monitor.store(1, slot(systolic = 134, diastolic = 88, pulse = 70, number = 2, day = 10, hour = 19, minute = 2))
        monitor.store(2, slot(number = 3, day = 12, hour = 8, minute = 15, irregular = true))
        family.pair(
            BleDiscoveredDevice(
                address = "D3:C7:69:F4:1B:21",
                name = "X2+ Connect_D3C769F41B21",
                rssi = -56,
                suggestedCapabilities = emptySet(),
                manufacturerData = mapOf(OmronGatt.COMPANY_ID to "080c0800f10003000003"),
            ),
            "Cuff",
        )
        val at = OmronModel.HEM_7188T1.settingsAddress + OmronModel.HEM_7188T1.clockOffset
        OmronClock.stamped(monitor.memory.copyOfRange(at, at + OmronClock.SIZE), LocalDateTime.ofInstant(phoneNow, zone))!!
            .copyInto(monitor.memory, at)
        return registry.devices.single()
    }

    private fun states(cuff: BleSensorDevice) = store.readings(cuff.id).associate { it.record!!.number to it.state }

    @Test
    fun `the readings the monitor dated are written when asked for, and the one from before its clock was set is not`() = runTest {
        val cuff = pairedWithHistory()
        assertTrue(records.stored.isEmpty())
        assertEquals(listOf(false, true, true), store.readings(cuff.id).sortedBy { it.record!!.number }.map { it.isEarlierWithTime })

        val result = earlier.import(cuff)

        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 2)), result)
        val pressure = records.stored.getValue("omron_bp_2_20261210190207") as BloodPressureRecord
        assertEquals(134.0, pressure.systolic.inMillimetersOfMercury, 0.0)
        assertEquals(Instant.parse("2026-12-10T18:02:07Z"), pressure.time)
        assertEquals(
            setOf("omron_bp_2_20261210190207", "omron_bp_2_20261210190207_pulse", "omron_bp_3_20261212081507", "omron_bp_3_20261212081507_pulse"),
            records.stored.keys,
        )
        assertEquals(
            mapOf(1 to OmronReading.State.BEFORE_PAIRING, 2 to OmronReading.State.TAKEN, 3 to OmronReading.State.TAKEN),
            states(cuff),
        )
        // The flag a reading carried stays with it.
        assertTrue(store.readings(cuff.id).first { it.record!!.number == 3 }.record!!.irregularPulse)
    }

    @Test
    fun `asked for twice, or synced after, the earlier readings are written once`() = runTest {
        val cuff = pairedWithHistory()
        earlier.import(cuff)
        val inserts = records.inserts.size

        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 0)), earlier.import(cuff))
        monitor.store(3, slot(number = 4, day = 14, hour = 7, minute = 30))
        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 1)), sync.sync(cuff))

        assertEquals(inserts + 1, records.inserts.size)
        assertEquals(OmronReading.State.TAKEN, states(cuff)[2])
        assertEquals(OmronReading.State.BEFORE_PAIRING, states(cuff)[1])
    }

    @Test
    fun `without the grant the earlier readings wait for it, and the result says which`() = runTest {
        val cuff = pairedWithHistory()
        val all = granted
        granted = emptySet()

        val waiting = earlier.import(cuff) as DeviceSyncResult.Succeeded

        assertEquals(0, waiting.written[SyncTally.READINGS])
        assertTrue(waiting.withheldPermissions.isNotEmpty())
        assertTrue(records.stored.isEmpty())

        // Granted, the next pass of the sink writes what it kept: a sync, or the app's next start.
        granted = all
        sink.retryPending(cuff)
        assertEquals(4, records.stored.size)
    }
}
