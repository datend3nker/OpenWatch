package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import io.mockk.coEvery
import io.mockk.mockk
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.activityimport.RouteElevationCorrector
import tech.mmarca.openwatch.core.geo.SharedElevationTiles
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.FakeHealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.data.repository.contract.HuaweiEcgRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SyncFailure
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration
import tech.mmarca.openwatch.domain.model.HuaweiWellnessMetric
import tech.mmarca.openwatch.healthconnect.HealthConnectReads
import tech.mmarca.openwatch.wearlink.WearLinkEcg
import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording

/** A paired band's sync, against the simulated Band 11. */
class HuaweiSyncTest {

    private val registry = FakeDeviceRegistry()
    private val state = FakeDeviceStateRepository()
    private val store = HuaweiStore(state, testSeal())
    private val radio = FakeHuaweiRadio()
    private val sessions = HuaweiSessions(radio, store, HuaweiHeldLinks())
    private var clock = Instant.parse("2026-12-18T16:00:00Z")
    private val zone = ZoneId.of("Europe/Madrid")
    private val records = FakeHealthRecordStore()
    private var granted = HuaweiDayTestData.ALL_WRITES
    private val reads = mockk<HealthConnectReads> { coEvery { grantedPermissions() } answers { granted } }
    private val day = HuaweiDaySync(store, records, reads, { clock }, { zone })
    private val wellness = FakeHuaweiWellnessRepository()
    private val sleep = HuaweiSleepSync(store, records, reads, wellness, { clock }, { zone })
    private val stress = HuaweiStressSync(store, wellness) { clock }
    private val ecgs = FakeEcgRepository()
    private val ecg = HuaweiEcgSync(ecgs) { clock }
    private val dictionary = HuaweiDictionaryPass(store, records, reads, wellness, { clock }, { zone })
    private val activities = RecordingActivities()
    /** OpenVitals' elevation tiles as OpenWatch holds them: none until a test gives some. */
    private var tileHeight: ((Double, Double) -> Double?)? = null
    private val tiles = object : SharedElevationTiles {
        override val hasTiles get() = tileHeight != null
        override fun elevationAt(latitude: Double, longitude: Double) = tileHeight?.invoke(latitude, longitude)
    }
    private val workoutSync = HuaweiWorkoutSync(store, activities, records, reads, RouteElevationCorrector(tiles), { clock }, { zone })
    private val sync = HuaweiSyncService(registry, store, sessions, day, sleep, stress, ecg, dictionary, workoutSync, HuaweiBandCheckIn(store, registry, { clock }, { zone }), { clock })

    private suspend fun paired(): BleSensorDevice {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { clock }, { zone }, "Pixel",
        )
        val band = BleDiscoveredDevice(
            address = "64:79:24:8A:A3:F7",
            name = "HUAWEI Band 11-3F7",
            rssi = null,
            suggestedCapabilities = emptySet(),
            classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE),
        )
        return (onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded).device
    }

    @Test
    fun `a sync opens a session under the kept token, sets the clock and reads the battery`() = runTest {
        val device = paired()
        radio.battery = 41

        val result = sync.sync(device)

        assertTrue(result is DeviceSyncResult.Succeeded)
        val updated = registry.devices.single()
        assertEquals(41, updated.batteryPercent)
        assertEquals(clock, updated.lastSyncedAt)
        val band = radio.sessions.last().first
        // No PIN and no pairing: only the session's own exchange.
        assertFalse(band.received.any { it.isOf(0x01, 0x2C) })
        assertTrue(band.received.any { it.isOf(0x01, 0x05) })
        // The software did not change, so the band is not asked again what it can do.
        assertFalse(band.received.any { it.isOf(0x01, 0x02) })
    }

    @Test
    fun `a band that refuses its clock, battery and name late in a link still syncs, and keeps what was read before`() = runTest {
        val device = paired()
        val refused = huaweiTlv { int(0x7F, 100_004) }
        radio.configure = { band -> for (question in listOf(0x05, 0x07, 0x08)) band.commands[0x01 to question] = { refused } }

        val result = sync.sync(device)

        assertTrue(result is DeviceSyncResult.Succeeded)
        assertEquals("Candy-B19FB", store.bandInfo(device.id)?.model)
        assertEquals(clock, registry.devices.single().lastSyncedAt)
    }

    @Test
    fun `a sync the band revokes part-way goes on in a new session, from where it stopped`() = runTest {
        val device = paired()
        val before = radio.sessions.size
        var dials = 0
        radio.configure = { band -> if (dials++ == 0) band.revokeAfter = 4 }

        val result = sync.sync(device)

        assertTrue(result is DeviceSyncResult.Succeeded)
        assertEquals(before + 2, radio.sessions.size)
        assertTrue(radio.sessions[before].first.revoked)
        assertEquals(clock, registry.devices.single().lastSyncedAt)
    }

    @Test
    fun `new software on the band has it asked again what it can do`() = runTest {
        val device = paired()
        radio.software = "6.0.0.140(SP7C00M02)"

        sync.sync(device)

        assertTrue(radio.sessions.last().first.received.any { it.isOf(0x01, 0x02) })
        assertEquals("6.0.0.140(SP7C00M02)", store.capabilitiesSoftware(device.id))
    }

    @Test
    fun `a band that refuses the key three times in a row asks to be paired again, and is marked so until a session goes through`() = runTest {
        val device = paired()
        radio.tokens.clear()

        // A band can refuse a good key for a while: the first two refusals are worth another try.
        repeat(2) {
            assertEquals(SyncFailure.Interrupted, (sync.sync(device) as DeviceSyncResult.Failed).failure)
            assertFalse(store.isRefused(device.id))
        }
        val result = sync.sync(device) as DeviceSyncResult.Failed

        assertEquals(SyncFailure.Described(R.string.huawei_sync_pair_again), result.failure)
        assertTrue(store.isRefused(device.id))
        assertEquals(null, registry.devices.single().lastSyncedAt)
    }

    @Test
    fun `a key refused once and taken again is a good one, the count of refusals started over`() = runTest {
        val device = paired()
        val tokens = radio.tokens.toMap()
        radio.tokens.clear()

        assertEquals(SyncFailure.Interrupted, (sync.sync(device) as DeviceSyncResult.Failed).failure)
        assertEquals(1, store.keyRefusals(device.id))
        radio.tokens += tokens

        assertTrue(sync.sync(device) is DeviceSyncResult.Succeeded)
        assertEquals(0, store.keyRefusals(device.id))
        assertFalse(store.isRefused(device.id))
    }

    @Test
    fun `a band out of reach is a failure worth another try`() = runTest {
        val device = paired()
        radio.unreachable = true
        val mark = HuaweiLog.mark()

        val result = sync.sync(device) as DeviceSyncResult.Failed

        assertEquals(SyncFailure.Unreachable, result.failure)
        assertTrue(result.failure.transient)
        assertTrue(HuaweiLog.lines(since = mark).last().endsWith("sync failed: band out of reach"))
    }

    @Test
    fun `a band with no key kept is paired again, never dialled`() = runTest {
        val device = paired()
        state.forget(device.id)
        val sessionsBefore = radio.sessions.size

        val result = sync.sync(device) as DeviceSyncResult.Failed

        assertEquals(SyncFailure.Described(R.string.huawei_sync_pair_again), result.failure)
        assertEquals(sessionsBefore, radio.sessions.size)
    }

    @Test
    fun `the band's minutes reach Health Connect, and the next sync starts a little before the last one`() = runTest {
        val device = paired()
        radio.configure = { band -> HuaweiDayTestData.answerMinutes(band, base = 1_766_066_400L) }

        val result = sync.sync(device) as DeviceSyncResult.Succeeded

        assertEquals(2, result.written[SyncTally.STEP_MINUTES])
        assertEquals(2, result.written[SyncTally.HEART_RATE_SAMPLES])
        assertTrue(records.stored.keys.any { it.startsWith(HuaweiDayImport.STEPS_PREFIX) })
        assertEquals(1_766_066_400L + 120, store.dayCursor(device.id))
        val asked = radio.sessions.last().first.received.first { it.isOf(0x07, 0x0A) }.tlv()
        assertEquals((clock.epochSecond - HuaweiDaySync.FIRST_SYNC.seconds).toInt(), asked.int(0x03))

        sync.sync(device)

        val again = radio.sessions.last().first.received.first { it.isOf(0x07, 0x0A) }.tlv()
        assertEquals((1_766_066_400L + 120 - HuaweiDaySync.OVERLAP.seconds).toInt(), again.int(0x03))
    }

    @Test
    fun `a type without its write grant is left out and named, the rest written`() = runTest {
        val device = paired()
        radio.configure = { band -> HuaweiDayTestData.answerMinutes(band, base = 1_766_066_400L) }
        granted = granted - HuaweiDayTestData.write(androidx.health.connect.client.records.OxygenSaturationRecord::class)

        val result = sync.sync(device) as DeviceSyncResult.Succeeded

        assertEquals(setOf(HealthSeries.OXYGEN_SATURATION), result.skipped.map { it.series }.toSet())
        assertFalse(records.stored.keys.any { it.startsWith(HuaweiDayImport.OXYGEN_PREFIX) })
        assertTrue(records.stored.keys.any { it.startsWith(HuaweiDayImport.STEPS_PREFIX) })
    }

    @Test
    fun `a band's nights reach Health Connect as sleep sessions with their stages`() = runTest {
        val device = paired()
        val bed = 1_766_009_400
        val file = SleepFiles.file(
            listOf(
                SleepFiles.Night(
                    start = bed,
                    end = bed + 8 * 3600,
                    figures = listOf(
                        SleepFiles.long(HuaweiSleepFile.BED_TIME, bed.toLong()),
                        SleepFiles.long(HuaweiSleepFile.FALL_ASLEEP, bed + 1200L),
                        SleepFiles.int(HuaweiSleepFile.VALID_DATA, 1),
                        SleepFiles.int(HuaweiSleepFile.AVERAGE_BREATH, 14),
                        SleepFiles.int(HuaweiSleepFile.SLEEP_SCORE, 77),
                    ),
                    runs = listOf(1200 to 4, 3600 to 1, 1800 to 3),
                ),
            ),
        )
        radio.configure = { band -> band.serveFiles({ type, _ -> file.takeIf { type == HuaweiFileType.SEQUENCE_DATA } }) }

        val result = sync.sync(device) as DeviceSyncResult.Succeeded

        assertEquals(1, result.written[SyncTally.SLEEP_NIGHTS])
        val night = records.stored.values.filterIsInstance<androidx.health.connect.client.records.SleepSessionRecord>().single()
        assertEquals(3, night.stages.size)
        assertEquals(bed.toLong(), night.startTime.epochSecond)
        assertEquals(14.0, records.stored.values.filterIsInstance<androidx.health.connect.client.records.RespiratoryRateRecord>().single().rate, 0.0)
        assertEquals(bed + 8 * 3600L, store.sleepCursor(device.id))
        val asked = radio.sessions.last().first.received.first { it.isOf(0x2C, 0x01) }.tlv()
        assertEquals(700013, asked.int(0x0C))
        // The score has no Health Connect type: it is kept in the band's own table.
        assertEquals(listOf(77L), wellness.of(HuaweiWellnessMetric.SLEEP_SCORE))
    }

    /** The band's basic sleep: [runs] as kind (6 light, 7 deep), start and minutes, in one frame. */
    private fun FakeHuaweiBand.answerBasicSleep(runs: List<Triple<Int, Long, Int>>) {
        commands[HuaweiFitnessData.SERVICE to HuaweiFitnessData.SLEEP_COUNT] = { huaweiTlv { child(0x81) { short(0x02, 1) } } }
        commands[HuaweiFitnessData.SERVICE to HuaweiFitnessData.SLEEP_FRAME] = {
            huaweiTlv {
                child(0x81) {
                    short(0x02, 0)
                    for ((kind, start, minutes) in runs) {
                        child(0x83) {
                            byte(0x04, kind)
                            bytes(0x05, byteArrayOf((start shr 24).toByte(), (start shr 16).toByte(), (start shr 8).toByte(), start.toByte(), (minutes shr 8).toByte(), minutes.toByte()))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `with TruSleep off, the band's basic light and deep sleep is the night, where TruSleep gave none`() = runTest {
        val device = paired()
        store.putChoices(device.id, HuaweiChoices(truSleep = false), sent = true)
        val bed = 1_766_009_400L
        radio.configure = { band ->
            band.serveFiles({ _, _ -> null })
            band.answerBasicSleep(listOf(Triple(6, bed, 60), Triple(7, bed + 3600, 90), Triple(6, bed + 9000, 120)))
        }

        val result = sync.sync(device) as DeviceSyncResult.Succeeded

        assertEquals(1, result.written[SyncTally.SLEEP_NIGHTS])
        val night = records.stored.values.filterIsInstance<androidx.health.connect.client.records.SleepSessionRecord>().single()
        assertEquals(bed, night.startTime.epochSecond)
        assertEquals(
            listOf(
                androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_LIGHT,
                androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_DEEP,
                androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_LIGHT,
            ),
            night.stages.map { it.stage },
        )
        assertEquals(bed + 9000 + 7200, store.sleepCursor(device.id))
    }

    @Test
    fun `with TruSleep on, its night stands alone and the basic sleep is not asked`() = runTest {
        val device = paired()
        radio.configure = { band ->
            band.serveFiles({ _, _ -> null })
            band.answerBasicSleep(listOf(Triple(6, 1_766_009_400L, 60)))
        }

        sync.sync(device)

        assertTrue(records.stored.values.none { it is androidx.health.connect.client.records.SleepSessionRecord })
        assertTrue(radio.sessions.last().first.received.none { it.isOf(HuaweiFitnessData.SERVICE, HuaweiFitnessData.SLEEP_COUNT) })
    }

    @Test
    fun `a band's stress readings are kept in its own table, and asked for again from the newest`() = runTest {
        val device = paired()
        val figures = List(12) { 1.5f + it }
        val file = StressFiles.file(listOf(HuaweiStressReading(1_766_000_000, 1_766_001_800, 35, 2), HuaweiStressReading(1_766_002_000, 1_766_003_800, 64, 3, figures)))
        radio.configure = { band -> band.serveFiles({ type, _ -> file.takeIf { type == HuaweiFileType.RRI } }) }

        sync.sync(device)
        sync.sync(device)

        assertEquals(listOf(35L, 64L), wellness.of(HuaweiWellnessMetric.STRESS))
        assertEquals(listOf(2L, 3L), wellness.of(HuaweiWellnessMetric.STRESS_LEVEL))
        val asked = radio.sessions.last().first.received.first { it.isOf(0x2C, 0x01) && it.tlv().byte(0x02) == 0x10 }.tlv()
        assertEquals("rrisqi_data.bin", asked.string(0x01))
        assertEquals(1_766_003_800 - 3600, asked.int(0x05))
        // The newest reading is what the band's stress measuring can be started from again.
        val calibration = store.stressCalibration(device.id)!!
        assertEquals(64, calibration.score)
        assertEquals(1_766_003_800L, calibration.endEpochSecond)
        assertEquals(figures, calibration.features)
    }

    @Test
    fun `a band's ECGs go to the ECG tables in microvolts, asked for again from just after the newest`() = runTest {
        // The Band 11's abilities, and the ECG's (bit 106, the third of the fourteenth byte).
        val withEcg = Band11.EXPAND.copyOf().also { it[13] = (it[13].toInt() or 0x04).toByte() }
        val start = clock.epochSecond - 3_600
        val flat = HuaweiEcgReading(start, start + 30, 72, FloatArray(15_000) { 250_000f })
        radio.configure = { band ->
            band.commands[0x01 to 0x37] = { huaweiTlv { bytes(0x01, withEcg) } }
            band.serveFiles({ type, _ -> EcgFiles.file(listOf(flat)).takeIf { type == HuaweiFileType.ECG } })
        }
        val device = paired()

        sync.sync(device)
        sync.sync(device)

        val recording = ecgs.recordings.values.single()
        assertEquals(start * 1000, recording.epochMillis)
        assertEquals(500, recording.sampleRateHz)
        assertEquals(15_000, recording.sampleCount)
        // A flat trace shows no beats to count: the band's own average stands.
        assertEquals(72, recording.bpm)
        assertEquals(15_000 / WearLinkEcg.CHUNK_SAMPLES, ecgs.chunks.size)
        assertEquals(250, ecgs.chunks.values.first().microvolts.first())
        val asked = radio.sessions.last().first.received.last { it.isOf(0x2C, 0x01) && it.tlv().byte(0x02) == 0x18 }.tlv()
        assertEquals(HuaweiEcgFile.FILE_NAME, asked.string(0x01))
        assertEquals((start + 1).toInt(), asked.int(0x05))
    }

    @Test
    fun `the band's checks of the rhythm go to its own table, and a finding with no known meaning is left out`() = runTest {
        val at = clock.toEpochMilli() - 3_600_000
        radio.configure = { band ->
            band.answerDictionary(
                mapOf(
                    HuaweiDictionarySync.ARRHYTHMIA_CLASS to listOf(
                        FakeDictionaryEntry(at, at + 30_000, mapOf(HuaweiDictionarySync.ARRHYTHMIA_FINDING to 3.0)),
                        FakeDictionaryEntry(at + 60_000, at + 90_000, mapOf(HuaweiDictionarySync.ARRHYTHMIA_FINDING to 1.0), asFloats = true),
                        FakeDictionaryEntry(at + 120_000, at + 120_000, mapOf(HuaweiDictionarySync.ARRHYTHMIA_FINDING to 9.0)),
                    ),
                ),
            )
        }
        val device = paired()

        sync.sync(device)

        assertEquals(listOf(3L, 1L), wellness.of(HuaweiWellnessMetric.ARRHYTHMIA))
    }

    @Test
    fun `a check of the rhythm with no start is placed when it was saved, in seconds or milliseconds`() {
        val savedSeconds = 1_766_000_000L
        fun saved(value: Long) = HuaweiDictionaryEntry(0, 0, 0, mapOf(HuaweiDictionarySync.ARRHYTHMIA_FINDING to 2.0, HuaweiDictionarySync.ARRHYTHMIA_SAVED to value.toDouble()), emptyMap())

        assertEquals(savedSeconds * 1000, HuaweiDictionaryPass.arrhythmia(saved(savedSeconds)).single().start.toEpochMilli())
        assertEquals(savedSeconds * 1000, HuaweiDictionaryPass.arrhythmia(saved(savedSeconds * 1000)).single().start.toEpochMilli())
        assertTrue(HuaweiDictionaryPass.arrhythmia(HuaweiDictionaryEntry(0, 0, 0, mapOf(HuaweiDictionarySync.ARRHYTHMIA_FINDING to 2.0), emptyMap())).isEmpty())
    }

    /** The ECG tables, by each recording's and each chunk's start. */
    private class FakeEcgRepository : HuaweiEcgRepository {
        val recordings = linkedMapOf<Long, WearLinkEcgRecording>()
        val chunks = linkedMapOf<Long, WearLinkEcgChunk>()

        override suspend fun latestStart(deviceId: String): Long? = recordings.keys.maxOrNull()

        override suspend fun store(deviceId: String, recordings: List<WearLinkEcgRecording>, chunks: List<WearLinkEcgChunk>) {
            recordings.forEach { this.recordings[it.epochMillis] = it }
            chunks.forEach { this.chunks[it.epochMillis] = it }
        }
    }

    @Test
    fun `heart rate variability reaches Health Connect, the mood and apnea risk the band's own table`() = runTest {
        val device = paired()
        val at = clock.toEpochMilli() - 3_600_000
        radio.configure = { band ->
            band.answerDictionary(
                mapOf(
                    HuaweiDictionarySync.HRV_CLASS to listOf(FakeDictionaryEntry(at, at + 60_000, mapOf(HuaweiDictionarySync.HRV_RMSSD to 42.0))),
                    HuaweiDictionarySync.EMOTION_CLASS to listOf(
                        FakeDictionaryEntry(at, at + 1_800_000, mapOf(HuaweiDictionarySync.EMOTION_STATUS to 3.0, HuaweiDictionarySync.EMOTION_VALENCE to 2.0)),
                    ),
                    HuaweiDictionarySync.APNEA_CLASS to listOf(FakeDictionaryEntry(at, at + 28_800_000, mapOf(HuaweiDictionarySync.APNEA_LEVEL to 1.0))),
                ),
            )
        }

        sync.sync(device)

        val hrv = records.stored.values.filterIsInstance<androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord>().single()
        assertEquals(42.0, hrv.heartRateVariabilityMillis, 0.0)
        assertEquals(listOf(3L), wellness.of(HuaweiWellnessMetric.EMOTION))
        assertEquals(listOf(2L), wellness.of(HuaweiWellnessMetric.EMOTION_VALENCE))
        assertEquals(listOf(1L), wellness.of(HuaweiWellnessMetric.SLEEP_APNEA))
        assertEquals(at + 60_000, store.dictionaryCursor(device.id, HuaweiDictionarySync.HRV_CLASS))
    }

    /** Makes the watch one with a cuff (bit 59, the fourth of the eighth byte) that holds [readings], at a batch each. */
    private fun withCuff(vararg readings: FakeDictionaryEntry) {
        val abilities = Band11.EXPAND.copyOf().also { it[7] = (it[7].toInt() or 0x08).toByte() }
        radio.configure = { band ->
            band.commands[0x01 to 0x37] = { huaweiTlv { bytes(0x01, abilities) } }
            band.answerDictionary(mapOf(HuaweiDictionarySync.BLOOD_PRESSURE_CLASS to readings.toList()), batch = 1)
        }
    }

    private fun reading(at: Long, systolic: Double, diastolic: Double, pulse: Double) = FakeDictionaryEntry(
        at,
        at,
        mapOf(
            HuaweiDictionarySync.BLOOD_PRESSURE_SYSTOLIC to systolic,
            HuaweiDictionarySync.BLOOD_PRESSURE_DIASTOLIC to diastolic,
            HuaweiDictionarySync.BLOOD_PRESSURE_PULSE to pulse,
        ),
    )

    @Test
    fun `a cuff's readings reach Health Connect with their pulse, and one it cannot hold is left out`() = runTest {
        val at = clock.toEpochMilli() - 3_600_000
        // The second is over the 200 mmHg a Health Connect record takes.
        withCuff(reading(at, 124.0, 79.0, 66.0), reading(at + 60_000, 214.0, 121.0, 88.0), reading(at + 120_000, 118.0, 76.0, 0.0))
        val device = paired()

        val first = sync.sync(device) as DeviceSyncResult.Succeeded
        val second = sync.sync(device) as DeviceSyncResult.Succeeded

        val pressures = records.stored.values.filterIsInstance<BloodPressureRecord>().sortedBy { it.time }
        assertEquals(listOf(124.0, 118.0), pressures.map { it.systolic.inMillimetersOfMercury })
        assertEquals(listOf(79.0, 76.0), pressures.map { it.diastolic.inMillimetersOfMercury })
        assertEquals(listOf(at, at + 120_000), pressures.map { it.time.toEpochMilli() })
        val pulse = records.stored.values.filterIsInstance<HeartRateRecord>().single()
        assertEquals(listOf(66L), pulse.samples.map { it.beatsPerMinute })
        assertEquals(2, first.written[SyncTally.READINGS])
        assertEquals(null, second.written[SyncTally.READINGS])
        assertEquals(at + 120_000, store.dictionaryCursor(device.id, HuaweiDictionarySync.BLOOD_PRESSURE_CLASS))
    }

    @Test
    fun `without the grant a cuff's readings wait on the watch, and come once it is given`() = runTest {
        val at = clock.toEpochMilli() - 3_600_000
        val grant = HuaweiDayTestData.write(BloodPressureRecord::class)
        withCuff(reading(at, 124.0, 79.0, 66.0))
        granted = HuaweiDayTestData.ALL_WRITES - grant
        val device = paired()

        val withheld = sync.sync(device) as DeviceSyncResult.Succeeded

        assertTrue(records.stored.values.none { it is BloodPressureRecord })
        assertEquals(setOf(grant), withheld.skipped.single { it.series == HealthSeries.RECORDS }.permissions)
        assertEquals(null, store.dictionaryCursor(device.id, HuaweiDictionarySync.BLOOD_PRESSURE_CLASS))

        granted = HuaweiDayTestData.ALL_WRITES
        sync.sync(device)

        assertEquals(124.0, records.stored.values.filterIsInstance<BloodPressureRecord>().single().systolic.inMillimetersOfMercury, 0.0)
    }

    @Test
    fun `a band with no cuff is not asked for blood pressure`() = runTest {
        radio.configure = { band -> band.answerDictionary(emptyMap()) }
        val device = paired()

        sync.sync(device)

        val asked = radio.sessions.last().first.received.mapNotNull { packet -> packet.takeIf { it.isOf(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND) }?.let { HuaweiP2P.parse(it.tlv()) } }
            .filter { it.command == HuaweiP2P.DATA }
            .map { HuaweiTlv.parse(it.data!!, 1).int(0x02) }
        assertTrue(HuaweiDictionarySync.HRV_CLASS in asked)
        assertFalse(HuaweiDictionarySync.BLOOD_PRESSURE_CLASS in asked)
    }

    @Test
    fun `a band with a barometer has its altitude through the day kept in its own table, in centimetres`() = runTest {
        // The Band 11's abilities, and the altitude's (bit 72, the lowest of the tenth byte).
        val withBarometer = Band11.EXPAND.copyOf().also { it[9] = (it[9].toInt() or 0x01).toByte() }
        val at = clock.toEpochMilli() - 3_600_000
        radio.configure = { band ->
            band.commands[0x01 to 0x37] = { huaweiTlv { bytes(0x01, withBarometer) } }
            band.answerDictionary(
                mapOf(
                    HuaweiDictionarySync.ALTITUDE_CLASS to listOf(
                        FakeDictionaryEntry(at, at, mapOf(HuaweiDictionarySync.ALTITUDE_METRES to 657.254)),
                        FakeDictionaryEntry(at + 60_000, at + 60_000, mapOf(HuaweiDictionarySync.ALTITUDE_METRES to 661.5), asFloats = true),
                        // No barometer on the Earth reads this: left out.
                        FakeDictionaryEntry(at + 120_000, at + 120_000, mapOf(HuaweiDictionarySync.ALTITUDE_METRES to 40_000.0)),
                    ),
                ),
            )
        }
        val device = paired()

        sync.sync(device)

        assertEquals(listOf(65_725L, 66_150L), wellness.of(HuaweiWellnessMetric.ALTITUDE))
        assertEquals(at + 120_000, store.dictionaryCursor(device.id, HuaweiDictionarySync.ALTITUDE_CLASS))
    }

    @Test
    fun `a band that goes silent part-way through its altitudes keeps what came, and the next sync goes on from there`() = runTest {
        val withBarometer = Band11.EXPAND.copyOf().also { it[9] = (it[9].toInt() or 0x01).toByte() }
        val at = clock.toEpochMilli() - 3_600_000
        val altitudes = (0 until 4).map { FakeDictionaryEntry(at + it * 60_000L, at + it * 60_000L, mapOf(HuaweiDictionarySync.ALTITUDE_METRES to 600.0 + it)) }
        var silentAfter: Int? = 1
        radio.configure = { band ->
            band.commands[0x01 to 0x37] = { huaweiTlv { bytes(0x01, withBarometer) } }
            band.answerDictionary(mapOf(HuaweiDictionarySync.ALTITUDE_CLASS to altitudes), silentAfter = silentAfter)
        }
        val device = paired()
        val mark = HuaweiLog.mark()

        sync.sync(device)

        assertEquals(listOf(60_000L, 60_100L), wellness.of(HuaweiWellnessMetric.ALTITUDE))
        // What a wearer whose band shows no altitude can send: that the band offers it, and where it stopped.
        val log = HuaweiLog.lines(since = mark).joinToString("\n")
        assertTrue(log, "sync start: requested" in log)
        assertTrue(log, "altitude offered (bit 72)" in log)
        assertTrue(log, "altitude: 2 entr(ies), then no answer" in log)
        assertTrue(log, "sync done in 1 session(s)" in log)
        assertEquals(at + 60_000, store.dictionaryCursor(device.id, HuaweiDictionarySync.ALTITUDE_CLASS))

        silentAfter = null
        sync.sync(device)

        assertEquals(listOf(60_000L, 60_100L, 60_200L, 60_300L), wellness.of(HuaweiWellnessMetric.ALTITUDE))
    }

    @Test
    fun `a band that does not say it has a barometer is not asked its altitude`() = runTest {
        val device = paired()
        radio.configure = { band -> band.answerDictionary(emptyMap()) }
        val mark = HuaweiLog.mark()

        sync.sync(device)

        val log = HuaweiLog.lines(since = mark).joinToString("\n")
        assertTrue(log, "altitude not offered (bit 72)" in log)

        val asked = radio.sessions.last().first.received
            .mapNotNull { HuaweiP2P.parse(it.tlv()) }
            .filter { it.command == HuaweiP2P.DATA }
            .map { HuaweiTlv.parse(it.data!!, 1).int(0x02) }
        assertTrue(asked.isNotEmpty())
        assertFalse(HuaweiDictionarySync.ALTITUDE_CLASS in asked)
    }

    @Test
    fun `a band's workouts are written as sessions with their series, each once`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val run = FakeWorkout(4, start, start + 1800, 1, 310, 5021, 5400, listOf(Triple(120, 28, 160), Triple(130, 30, 165)))
        radio.configure = { band -> band.answerWorkouts(listOf(run)) }

        val result = sync.sync(device) as DeviceSyncResult.Succeeded
        // The band lists it again, as it ended after the start of the range asked.
        clock = clock.plusSeconds(1_800)
        val next = sync.sync(device) as DeviceSyncResult.Succeeded

        assertEquals(1, result.written[SyncTally.WORKOUTS])
        assertEquals(null, next.written[SyncTally.WORKOUTS])
        assertEquals(1, radio.sessions.sumOf { (band, _) -> band.received.count { it.isOf(0x17, 0x0A) } })
        val written = activities.written.single()
        assertEquals(androidx.health.connect.client.records.ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, written.exerciseType)
        assertEquals(listOf(120L, 130L), written.bleSamples.heartRateSamples.map { it.beatsPerMinute })
        assertEquals(start, store.workoutCursor(device.id))
        assertTrue(records.stored.values.any { it is androidx.health.connect.client.records.Vo2MaxRecord })
    }

    @Test
    fun `a workout whose route did not come is read again until it does, and then no more`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val walk = FakeWorkout(4, start, start + 1800, 2, 120, 1500, 2000, listOf(Triple(100, 14, 110)), hasRoute = true)
        val file = huaweiRouteFile(start, latitude = 40.4168, longitude = -3.7038, steps = listOf(FakeRouteStep(1, 0f, 0f, 650), FakeRouteStep(5, 0f, 20f, 651)))
        var answers = false
        radio.configure = { band ->
            band.answerWorkouts(listOf(walk))
            band.serveFiles({ type, _ -> file.takeIf { answers && type == HuaweiFileType.GPS } })
        }

        sync.sync(device)
        answers = true
        repeat(2) {
            clock = clock.plusSeconds(1_800)
            sync.sync(device)
        }

        assertEquals(listOf(0, 2), activities.written.map { it.routePoints.size })
    }

    @Test
    fun `a workout missing something is let go a day after it ended`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val walk = FakeWorkout(4, start, start + 1800, 2, 120, 1500, 2000, listOf(Triple(100, 14, 110)))
        radio.configure = { band ->
            band.answerWorkouts(listOf(walk))
            band.commands[0x17 to 0x0A] = { null }
        }

        repeat(4) {
            sync.sync(device)
            clock = clock.plusSeconds(43_200)
        }

        // At once, half a day later and a day later, when it is past its day; then no more.
        assertEquals(3, activities.written.size)
        assertEquals(clock.epochSecond - 43_200 - 86_400 - 1, store.workoutCursor(device.id))
    }

    @Test
    fun `a long workout begun before the newest one written is written once it ends`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val run = FakeWorkout(5, start, start + 1800, 1, 310, 5021, 5400, listOf(Triple(120, 28, 160)))
        val hike = FakeWorkout(4, start - 7200, start + 9000, 2, 900, 20_000, 30_000, listOf(Triple(110, 14, 110)))
        val kept = mutableListOf(run)
        radio.configure = { band -> band.answerWorkouts(kept) }

        sync.sync(device)
        kept += hike
        clock = clock.plusSeconds(3_600)
        sync.sync(device)
        sync.sync(device)

        assertEquals(listOf(5021.0, 20_000.0), activities.written.map { it.distanceMeters })
        assertEquals(start, store.workoutCursor(device.id))
    }

    @Test
    fun `a workout whose samples the band does not answer for is written with its totals, and the next is still read`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val walk = FakeWorkout(4, start, start + 1800, 2, 120, 1500, 2000, listOf(Triple(100, 14, 110)))
        val run = FakeWorkout(5, start + 3600, start + 5400, 1, 300, 5000, 6000, listOf(Triple(140, 28, 160)))
        radio.configure = { band ->
            band.answerWorkouts(listOf(walk, run))
            // An older band that goes silent when asked a workout's samples.
            band.commands[0x17 to 0x0A] = { null }
        }

        sync.sync(device)

        assertEquals(2, activities.written.size)
        assertTrue(activities.written.all { it.bleSamples.heartRateSamples.isEmpty() })
        assertEquals(listOf(1500.0, 5000.0), activities.written.map { it.distanceMeters })
    }

    @Test
    fun `a workout the band showed for another app is left to that app, and the next sync passes it by`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val shown = FakeWorkout(5, start, start + 600, 1, 40, 1360, 600, listOf(Triple(90, 0, 100)))
        radio.configure = { band -> band.answerWorkouts(listOf(shown)) }
        // The band took the start a second after the phone's: within the minute allowed.
        store.putLinkedWorkout(device.id, start - 1)

        sync.sync(device)

        assertTrue(activities.written.isEmpty())
        assertEquals(start, store.workoutCursor(device.id))
    }

    @Test
    fun `a workout's route is fetched from its file and written with it, only the points within it`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val walk = FakeWorkout(4, start, start + 1800, 2, 120, 1500, 2000, listOf(Triple(100, 14, 110)), hasRoute = true)
        val route = huaweiRouteFile(
            start,
            latitude = 40.4168,
            longitude = -3.7038,
            steps = listOf(FakeRouteStep(1, 0f, 0f, 650), FakeRouteStep(5, 0f, 20f, 651), FakeRouteStep(5, 0f, 20f, 652), FakeRouteStep(3600, 0f, 20f, 653)),
        )
        val asked = mutableListOf<String?>()
        radio.configure = { band ->
            band.answerWorkouts(listOf(walk))
            band.serveFiles({ type, request -> route.takeIf { type == HuaweiFileType.GPS }?.also { asked += request.string(0x01) } })
        }

        sync.sync(device)

        assertEquals(listOf("4_gps.bin"), asked)
        val written = activities.written.single()
        // The point an hour after the workout's end is left out.
        assertEquals(listOf(start + 1, start + 6, start + 11), written.routePoints.map { it.time.epochSecond })
        assertEquals(listOf(650.0, 651.0, 652.0), written.routePoints.map { it.altitudeMeters })
        assertTrue(written.routePoints.zipWithNext().all { (a, b) -> b.latitude > a.latitude })
    }

    @Test
    fun `an older band's route comes from the files it names on its older file service`() = runTest {
        // A band whose routes are not on the newer file service (no bit 8 among its file bits).
        radio.configure = { band -> band.commands[0x01 to 0x31] = { huaweiTlv { byte(0x01, 0x0F); byte(0x02, 0x06); byte(0x03, 0x03) } } }
        val device = paired()
        val start = clock.epochSecond - 7200
        val walk = FakeWorkout(4, start, start + 1800, 2, 120, 1500, 2000, listOf(Triple(100, 14, 110)), hasRoute = true)
        val first = huaweiRouteFile(start, 40.4168, -3.7038, listOf(FakeRouteStep(1, 0f, 0f, 650), FakeRouteStep(5, 0f, 20f, 651)))
        val second = huaweiRouteFile(start + 60, 40.4170, -3.7038, listOf(FakeRouteStep(1, 0f, 0f, 655), FakeRouteStep(5, 0f, 20f, 656)))
        radio.configure = { band ->
            band.commands[0x01 to 0x31] = { huaweiTlv { byte(0x01, 0x0F); byte(0x02, 0x06); byte(0x03, 0x03) } }
            band.answerWorkouts(listOf(walk))
            band.serveOlderFiles(
                routes = { number -> if (number == 4) listOf("4_a.bin", "4_b.bin") else emptyList() },
                files = { name -> mapOf("4_a.bin" to first, "4_b.bin" to second)[name] },
            )
        }

        sync.sync(device)

        val written = activities.written.single()
        assertEquals(listOf(start + 1, start + 6, start + 61, start + 66), written.routePoints.map { it.time.epochSecond })
        assertEquals(listOf(650.0, 651.0, 655.0, 656.0), written.routePoints.map { it.altitudeMeters })
    }

    @Test
    fun `a band working in China's datum has its route turned into WGS-84, the datum kept from its answer`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val walk = FakeWorkout(4, start, start + 1800, 2, 120, 1500, 2000, listOf(Triple(100, 14, 110)), hasRoute = true)
        radio.configure = { band ->
            band.answerWorkouts(listOf(walk))
            band.serveFiles({ type, _ -> huaweiRouteFile(start, 39.915, 116.404, listOf(FakeRouteStep(1, 0f, 0f), FakeRouteStep(5, 0f, 20f))).takeIf { type == HuaweiFileType.GPS } })
            // Its GPS parameters say it takes positions in China's datum (bit 0x20).
            band.commands[0x18 to 0x01] = { huaweiTlv { child(0x81) { byte(0x02, 0x3F) } } }
        }

        sync.sync(device)

        val first = activities.written.single().routePoints.first()
        val (latitude, longitude) = HuaweiChinaCoordinates.toWgs84(39.915, 116.404)
        assertEquals(latitude, first.latitude, 1e-6)
        assertEquals(longitude, first.longitude, 1e-6)
        assertEquals(true, store.chinaDatum(device.id))
    }

    @Test
    fun `where OpenVitals' tiles cover the whole route, its altitudes and ascent are the tiles'`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        val hike = FakeWorkout(4, start, start + 1800, 4, 300, 2000, 3000, listOf(Triple(110, 12, 100)), hasRoute = true)
        val steps = listOf(FakeRouteStep(1, 0f, 0f)) + (1..59).map { FakeRouteStep(10, 0f, 20f) }
        radio.configure = { band ->
            band.answerWorkouts(listOf(hike))
            band.serveFiles({ type, _ -> huaweiRouteFile(start, 40.4168, -3.7038, steps).takeIf { type == HuaweiFileType.GPS } })
        }
        // A slope: a metre up for each ten north.
        tileHeight = { latitude, _ -> 600.0 + (latitude - 40.4168) * 11_100 }

        sync.sync(device)

        val written = activities.written.single()
        assertEquals(600.0, written.routePoints.first().altitudeMeters!!, 0.5)
        assertEquals(718.0, written.routePoints.last().altitudeMeters!!, 1.0)
        assertTrue(written.elevationGainedMeters!! > 100)
    }

    @Test
    fun `a workout the band kept no route for is written without one, and no file is asked`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        var askedForFile = false
        radio.configure = { band ->
            band.answerWorkouts(listOf(FakeWorkout(4, start, start + 1800, 1, 310, 5021, 5400, listOf(Triple(120, 28, 160)))))
            band.serveFiles({ type, _ -> if (type == HuaweiFileType.GPS) askedForFile = true; null })
        }

        sync.sync(device)

        assertTrue(activities.written.single().routePoints.isEmpty())
        assertFalse(askedForFile)
    }

    @Test
    fun `a band with no workouts is next asked from a day back, not the whole first window`() = runTest {
        val device = paired()

        sync.sync(device) as DeviceSyncResult.Succeeded

        assertEquals(clock.epochSecond - 86_400 - 1, store.workoutCursor(device.id))
    }

    @Test
    fun `a workout held back for a missing grant is not passed by`() = runTest {
        val device = paired()
        val start = clock.epochSecond - 7200
        radio.configure = { band -> band.answerWorkouts(listOf(FakeWorkout(4, start, start + 1800, 1, 310, 5021, 5400, listOf(Triple(120, 28, 160))))) }
        granted = granted - HuaweiDayTestData.write(androidx.health.connect.client.records.ExerciseSessionRecord::class)

        val result = sync.sync(device) as DeviceSyncResult.Succeeded

        assertEquals(setOf(HealthSeries.WORKOUTS), result.skipped.map { it.series }.toSet())
        assertTrue(activities.written.isEmpty())
        assertEquals(null, store.workoutCursor(device.id))
    }

    @Test
    fun `only the family's own devices are synced here`() = runTest {
        val device = paired()

        assertTrue(sync.canSync(device))
        assertFalse(sync.canSync(device.copy(integration = DeviceIntegration.WEAROS)))
        assertFalse(sync.canSync(device.copy(integration = null)))
    }
}
