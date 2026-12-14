package tech.mmarca.openwatch.devices.omron

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import io.mockk.coEvery
import io.mockk.mockk
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.lostKeySeal
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.FakeHealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.ble.GattLinkException
import tech.mmarca.openwatch.devices.core.measure.DeviceMeasurementSink
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SyncFailure
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * A paired monitor's sync, over the simulated monitor and the real measurement sink: what was
 * taken since the last reading reaches Health Connect once, dated from the monitor's own clock,
 * and what was there before, or has no date, does not.
 */
class OmronSyncTest {

    private val registry = FakeDeviceRegistry()
    private val state = FakeDeviceStateRepository()
    private val store = OmronStore(state, testSeal())
    private val radio = FakeOmronRadio()
    private val monitor get() = radio.monitor
    private val records = FakeHealthRecordStore()
    private var granted = setOf(BloodPressureRecord::class, HeartRateRecord::class).map { HealthPermission.getWritePermission(it) }.toSet()
    private val reads = mockk<HealthConnectReads> { coEvery { grantedPermissions() } answers { granted } }
    private val zone = ZoneId.of("Europe/Madrid")
    private val model = OmronModel.HEM_7188T1

    /** The evening the monitor is paired, and the next morning's sync: 08:00:30 in Madrid. */
    private val pairedAt = LocalDateTime.of(2026, 12, 13, 21, 45, 7)
    private var phoneNow = Instant.parse("2026-12-14T07:00:30Z")

    private val sink = DeviceMeasurementSink(registry, state, records, reads, mapOf(OmronFamily.FAMILY_ID to OmronMeasurementRecords())) { phoneNow }
    private val watch = OmronReadingWatch(registry, store, FakeOmronReadingScan()) {}
    private val family = OmronDeviceFamily(registry, state, store, radio, FakeWatchPairing(), watch, { pairedAt }, { zone })
    private val sync = OmronSyncService(registry, store, radio, sink, watch, { phoneNow }, { zone })

    private suspend fun paired(): BleSensorDevice {
        family.pair(
            BleDiscoveredDevice(
                address = "D3:C7:69:F4:1B:21",
                name = "X2+ Connect_D3C769F41B21",
                rssi = -56,
                suggestedCapabilities = emptySet(),
                manufacturerData = mapOf(OmronGatt.COMPANY_ID to "080c0800f10002000003"),
            ),
            "Cuff",
        )
        // The monitor's clock runs on: by the sync it says what the phone says.
        monitorClock(LocalDateTime.ofInstant(phoneNow, zone))
        return registry.devices.single()
    }

    private fun monitorClock(time: LocalDateTime) {
        val at = model.settingsAddress + model.clockOffset
        OmronClock.stamped(monitor.memory.copyOfRange(at, at + OmronClock.SIZE), time)!!.copyInto(monitor.memory, at)
    }

    private fun clockWrites() = monitor.commands.count {
        it[1] == 0x01.toByte() && it[2] == 0xC0.toByte() && OmronMemoryPackets.address(it) == model.mirrorAddress + model.clockOffset
    }

    @Test
    fun `a reading taken since the pairing is written once, with its pulse`() = runTest {
        val cuff = paired()
        monitor.store(0, slot(systolic = 128, diastolic = 82, pulse = 64, number = 1, day = 14, hour = 7, minute = 30))

        val result = sync.sync(cuff)

        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 1)), result)
        val pressure = records.stored.getValue("omron_bp_1_20261214073007") as BloodPressureRecord
        assertEquals(128.0, pressure.systolic.inMillimetersOfMercury, 0.0)
        assertEquals(82.0, pressure.diastolic.inMillimetersOfMercury, 0.0)
        assertEquals(Instant.parse("2026-12-14T06:30:07Z"), pressure.time)
        assertEquals(ZoneOffset.ofHours(1), pressure.zoneOffset)
        assertEquals("OMRON", pressure.metadata.device?.manufacturer)
        assertEquals("HEM-7188T1", pressure.metadata.device?.model)
        val pulse = records.stored.getValue("omron_bp_1_20261214073007_pulse") as HeartRateRecord
        assertEquals(64L, pulse.samples.single().beatsPerMinute)
        assertEquals(phoneNow, registry.devices.single().lastSyncedAt)

        // Read again, the same memory gives nothing new.
        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 0)), sync.sync(cuff))
        assertEquals(1, records.inserts.size)
    }

    @Test
    fun `what the monitor held when it was paired is kept as found and never written`() = runTest {
        monitor.store(0, slot(number = 41))
        monitor.store(1, slot(number = 42, irregular = true))
        val cuff = paired()
        monitor.store(2, slot(number = 43, day = 14, hour = 7, minute = 30, movement = true))

        sync.sync(cuff)

        assertEquals(setOf("omron_bp_43_20261214073007", "omron_bp_43_20261214073007_pulse"), records.stored.keys)
        val kept = store.readings(cuff.id)
        assertEquals(listOf(43, 42, 41), kept.map { it.record?.number })
        assertEquals(
            listOf(OmronReading.State.TAKEN, OmronReading.State.BEFORE_PAIRING, OmronReading.State.BEFORE_PAIRING),
            kept.map { it.state },
        )
        // The flags stay with the reading here: Health Connect has no place for them.
        assertTrue(kept[0].record!!.bodyMovement)
        assertTrue(kept[1].record!!.irregularPulse)
        assertEquals(43, store.lastNumber(cuff.id))
    }

    @Test
    fun `a monitor that has taken one reading gives that one, and the first sync after an empty pairing writes it`() = runTest {
        monitor.writtenSlots = 0
        val cuff = paired()
        monitor.store(0, slot(number = 1, day = 14, hour = 7, minute = 30))
        monitor.writtenSlots = 1

        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 1)), sync.sync(cuff))
        assertTrue(records.stored.containsKey("omron_bp_1_20261214073007"))
    }

    @Test
    fun `a reading is new by its number the nearer way round`() = runTest {
        monitor.store(0, slot(number = 0xFFFF))
        val cuff = paired()
        monitor.store(1, slot(number = 0, day = 14, hour = 7, minute = 30))

        sync.sync(cuff)

        assertTrue(records.stored.containsKey("omron_bp_0_20261214073007"))
        assertEquals(0, store.lastNumber(cuff.id))
    }

    @Test
    fun `the monitor's clock is set when it is off by more than a minute, and left when it is not`() = runTest {
        val cuff = paired()
        val writesAfterPairing = clockWrites()

        monitorClock(LocalDateTime.ofInstant(phoneNow, zone).minusSeconds(45))
        sync.sync(cuff)
        assertEquals(writesAfterPairing, clockWrites())

        monitorClock(LocalDateTime.ofInstant(phoneNow, zone).minusMinutes(3))
        sync.sync(cuff)
        assertEquals(writesAfterPairing + 1, clockWrites())
        val at = model.settingsAddress + model.clockOffset
        assertEquals(LocalDateTime.ofInstant(phoneNow, zone), OmronClock.time(monitor.memory.copyOfRange(at, at + OmronClock.SIZE)))
    }

    @Test
    fun `a clock left an hour behind still dates a reading right, counted back from the clock itself`() = runTest {
        val cuff = paired()
        // The phone says 08:00:30; the monitor, not moved with the clocks, says 07:00:30.
        monitorClock(LocalDateTime.of(2026, 12, 14, 7, 0, 30))
        // Taken half an hour ago by the monitor's reckoning: stamped 06:30:07.
        monitor.store(0, slot(number = 1, day = 14, hour = 6, minute = 30))

        sync.sync(cuff)

        val pressure = records.stored.getValue("omron_bp_1_20261214063007") as BloodPressureRecord
        assertEquals(Instant.parse("2026-12-14T06:30:07Z"), pressure.time)
    }

    @Test
    fun `a reading with no date is kept as such and written nowhere, now or at the next sync`() = runTest {
        val cuff = paired()
        monitor.store(0, slot(number = 1, month = 0, day = 0))

        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 0)), sync.sync(cuff))
        sync.sync(cuff)

        assertTrue(records.stored.isEmpty())
        val kept = store.readings(cuff.id).single()
        assertEquals(OmronReading.State.UNDATED, kept.state)
        assertNull(kept.atMillis)
    }

    @Test
    fun `a reading stamped after the monitor's own clock is read as the wall clock, and one from the future is undated`() = runTest {
        val cuff = paired()
        // The clock was set back since: it says 07:00, the readings 07:30 and tomorrow.
        monitorClock(LocalDateTime.of(2026, 12, 14, 7, 0, 0))
        monitor.store(0, slot(number = 1, day = 14, hour = 7, minute = 30))
        monitor.store(1, slot(number = 2, day = 15, hour = 7, minute = 30))

        sync.sync(cuff)

        assertEquals(Instant.parse("2026-12-14T06:30:07Z"), (records.stored.getValue("omron_bp_1_20261214073007") as BloodPressureRecord).time)
        assertEquals(2, records.stored.size)
        assertEquals(OmronReading.State.UNDATED, store.readings(cuff.id).first().state)
    }

    @Test
    fun `a reading that waits for its grant is said to, and is written by the sync after the grant`() = runTest {
        val cuff = paired()
        monitor.store(0, slot(number = 1, day = 14, hour = 7, minute = 30))
        granted = emptySet()

        val waiting = sync.sync(cuff) as DeviceSyncResult.Succeeded

        assertEquals(0, waiting.written[SyncTally.READINGS])
        assertEquals(HealthSeries.RECORDS, waiting.skipped.single().series)
        assertEquals(setOf(HealthPermission.getWritePermission(BloodPressureRecord::class)), waiting.withheldPermissions)
        assertTrue(records.stored.isEmpty())

        granted = setOf(BloodPressureRecord::class, HeartRateRecord::class).map { HealthPermission.getWritePermission(it) }.toSet()
        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 1)), sync.sync(cuff))
        assertEquals(2, records.stored.size)
    }

    @Test
    fun `a write Health Connect refuses fails the sync and keeps the reading for the next`() = runTest {
        val cuff = paired()
        monitor.store(0, slot(number = 1, day = 14, hour = 7, minute = 30))
        records.failure = { IllegalStateException("no") }

        val failed = sync.sync(cuff) as DeviceSyncResult.Failed
        assertEquals(SyncFailure.NotSaved, failed.failure)

        records.failure = { null }
        assertEquals(DeviceSyncResult.Succeeded(written = mapOf(SyncTally.READINGS to 1)), sync.sync(cuff))
    }

    @Test
    fun `a monitor that keeps another key asks to be paired again`() = runTest {
        val cuff = paired()
        monitor.keptKey = ByteArray(16) { 7 }

        val failed = sync.sync(cuff) as DeviceSyncResult.Failed

        assertEquals(SyncFailure.Described(R.string.omron_sync_pair_again), failed.failure)
    }

    @Test
    fun `a key the phone can no longer open asks for a new pairing without dialling`() = runTest {
        val cuff = paired()
        val links = radio.links.size
        val locked = OmronSyncService(registry, OmronStore(state, lostKeySeal()), radio, sink, watch, { phoneNow }, { zone })

        val failed = locked.sync(cuff) as DeviceSyncResult.Failed

        assertEquals(SyncFailure.Described(R.string.omron_sync_pair_again), failed.failure)
        assertEquals(links, radio.links.size)
    }

    @Test
    fun `a monitor out of reach is unreachable, and one that ends the session an interrupted sync`() = runTest {
        val cuff = paired()

        radio.failure = GattLinkException("Could not connect")
        assertEquals(DeviceSyncResult.Failed(SyncFailure.Unreachable), sync.sync(cuff))

        radio.failure = null
        monitor.endSessionOnReadAt = model.recordsAddress
        assertEquals(DeviceSyncResult.Failed(SyncFailure.Interrupted), sync.sync(cuff))
    }

    @Test
    fun `in a memory the monitor would not show at the pairing, what is new is what was taken since`() = runTest {
        // From the afternoon before the pairing (21:45), and with no date at all.
        monitor.store(0, slot(number = 4, day = 13, hour = 16, minute = 10))
        monitor.store(1, slot(number = 5, month = 0, day = 0))
        monitor.endSessionOnReadAt = model.recordsAddress
        val cuff = paired()
        monitor.endSessionOnReadAt = null
        monitor.store(2, slot(number = 6, day = 14, hour = 7, minute = 30))

        sync.sync(cuff)

        assertEquals(setOf("omron_bp_6_20261214073007", "omron_bp_6_20261214073007_pulse"), records.stored.keys)
        assertEquals(
            listOf(OmronReading.State.TAKEN, OmronReading.State.BEFORE_PAIRING, OmronReading.State.BEFORE_PAIRING),
            store.readings(cuff.id).map { it.state },
        )
        // From here on the numbers tell.
        assertTrue(store.isBaselined(cuff.id))
        monitor.store(3, slot(number = 7, day = 14, hour = 7, minute = 45))
        sync.sync(cuff)
        assertTrue(records.stored.containsKey("omron_bp_7_20261214074507"))
    }

    @Test
    fun `a reading the monitor dropped from its memory is dropped from what is kept`() = runTest {
        monitor.store(0, slot(number = 41))
        val cuff = paired()
        assertEquals(listOf(41), store.readings(cuff.id).map { it.record?.number })

        monitor.store(0, slot(number = 42, day = 14, hour = 7, minute = 30))
        sync.sync(cuff)

        assertEquals(listOf(42), store.readings(cuff.id).map { it.record?.number })
    }

    @Test
    fun `a kept reading reads back as it was kept, and other text does not`() {
        val reading = OmronReading(OmronReading.State.TAKEN, 1_797_230_207_000, 3600, slot(number = 9).toHexString())

        assertEquals(reading, OmronReading.decode(reading.encode()))
        assertEquals(reading.copy(atMillis = null), OmronReading.decode(reading.copy(atMillis = null).encode()))
        assertNull(OmronReading.decode("2|N|1|0|00"))
        assertNull(OmronReading.decode("1|X|1|0|${reading.slotHex}"))
        assertNull(OmronReading.decode("1|N|1|0|zz"))
        assertNull(OmronReading.decode(""))
    }
}
