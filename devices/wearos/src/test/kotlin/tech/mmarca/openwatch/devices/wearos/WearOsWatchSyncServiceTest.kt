package tech.mmarca.openwatch.devices.wearos

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSamples
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.data.repository.HealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncPhase
import tech.mmarca.openwatch.devices.core.sync.SyncTrigger
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncProgress
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration
import tech.mmarca.openwatch.healthconnect.DayTotals
import tech.mmarca.openwatch.healthconnect.HealthConnectReads
import tech.mmarca.openwatch.wearlink.DaySummary
import tech.mmarca.healthcalculations.model.WearSleepMinute
import tech.mmarca.healthcalculations.preferences.BodyProfile
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Metadata
import io.mockk.slot
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import tech.mmarca.openwatch.devices.core.sync.SyncBudget
import tech.mmarca.openwatch.devices.core.sync.SyncFailure
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SkipReason
import tech.mmarca.openwatch.devices.core.sync.SkippedSeries
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.devices.core.sync.ProgressUnit
import kotlinx.coroutines.withContext

/**
 * What a Wear OS sync does around the link. The watch is a fake here: the
 * paging, the cursor and what each failure tells the user are the part that
 * matters.
 */
class WearOsWatchSyncServiceTest {

    private val t0 = Instant.parse("2026-10-07T10:00:00Z")

    private val deviceRepository = mockk<DeviceRegistry>(relaxed = true)
    private val importRepository = mockk<HealthRecordStore>(relaxed = true)
    private val cursors = WearOsSyncCursorStore(FakeDeviceStateRepository())
    private val healthConnect = mockk<HealthConnectReads>(relaxed = true)
    private val linkStore = WearOsLinkStore(FakeSharedPreferences(), testSeal())
    private val zone: ZoneOffset = ZoneOffset.ofHours(2)

    /** Pages handed out in order; each pull consumes one. */
    private val pages = ArrayDeque<WearOsHeartRatePage?>()
    private val pullsSince = mutableListOf<Instant>()
    private var pullFailure: Throwable? = null

    /** Sleep pages the same way; with none queued the watch answers an empty page. */
    private val sleepPages = ArrayDeque<WearOsSleepMinutePage?>()
    private val sleepPullsSince = mutableListOf<Instant>()
    private var sleepPullFailure: Throwable? = null

    /** The minutes the watch holds; a pull answers those after `since`, [STEP_PAGE] at a time. */
    private val watchSteps = WatchStepMinutes()
    private val stepPullsSince = mutableListOf<Instant>()
    private var stepsNotPaired = false

    /** Floor pages the same way. */
    private val ascentPages = ArrayDeque<WearOsAscentPage>()
    private val ascentPullsSince = mutableListOf<Instant>()

    /** HRV pages the same way; with none queued the watch answers an empty page. */
    private val hrvPages = ArrayDeque<WearOsHrvPage?>()
    private val hrvPullsSince = mutableListOf<Instant>()

    /** Breathing rate pages; with none queued the watch answers an empty page. */
    private val respiratoryPages = ArrayDeque<WearOsRespiratoryPage>()
    private var respiratoryPulls = 0

    /** SpO2 pages; with none queued the watch answers an empty page. */
    private val spo2Pages = ArrayDeque<WearOsSpo2Page>()

    /** The skin temperature minutes the watch holds; a pull answers those after its cursor's time. */
    private val skinMinutes = mutableListOf<WearOsSkinMinute>()

    /**
     * The watch as the sync sees it: one `SINCE` pull per page, answered per series from the pages
     * and minutes above. A page's cursor names the newest time it held (`f.<millis>`), so every
     * pull is recorded by the time it reads after, as a time cursor would have been.
     */
    private val nodePort = object : WearOsNodePort {
        override suspend fun checkStatus(targetAddress: String?, targetName: String?) = WearOsCompanionStatus()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T : Any> pullSeries(targetAddress: String?, targetName: String?, series: WearSeries<T>, cursor: String): WearOsSeriesPage<T>? {
            asked += series.key to cursor
            val since by lazy { sinceOf(cursor) }
            val page: WearOsSeriesPage<*>? = when (series.key) {
                WearLinkProtocol.CAP_HEART_RATE -> {
                    pullsSince += since
                    // Pages first; once they run out, the configured failure.
                    if (pages.isEmpty()) pullFailure?.let { throw it }
                    pages.removeFirst()?.let { page(it.samples, it.hasMore, cursor) { sample -> sample.time } }
                }
                WearLinkProtocol.CAP_SLEEP_MINUTES -> {
                    sleepPullsSince += since
                    if (sleepPages.isEmpty()) sleepPullFailure?.let { throw it }
                    val pulled = sleepPages.removeFirstOrNull() ?: WearOsSleepMinutePage(emptyList(), hasMore = false)
                    page(pulled.minutes, pulled.hasMore, cursor) { it.time }
                }
                WearLinkProtocol.CAP_STEPS -> {
                    // A time position is a first pull or a window; the watch's own cursor names no time.
                    if (cursor.startsWith("t")) stepPullsSince += since
                    if (stepsNotPaired) null else watchSteps.page(cursor, STEP_PAGE)
                }
                WearLinkProtocol.CAP_ASCENT -> {
                    ascentPullsSince += since
                    val pulled = ascentPages.removeFirstOrNull() ?: WearOsAscentPage(emptyList(), hasMore = false)
                    page(pulled.minutes, pulled.hasMore, cursor) { it.start }
                }
                WearLinkProtocol.CAP_HRV -> {
                    hrvPullsSince += since
                    val pulled = if (hrvPages.isEmpty()) WearOsHrvPage(emptyList(), hasMore = false) else hrvPages.removeFirst()
                    pulled?.let { page(it.windows, it.hasMore, cursor) { window -> window.start } }
                }
                WearLinkProtocol.CAP_RESPIRATORY_RATE -> {
                    respiratoryPulls++
                    val pulled = respiratoryPages.removeFirstOrNull() ?: WearOsRespiratoryPage(emptyList(), hasMore = false)
                    page(pulled.windows, pulled.hasMore, cursor) { it.start }
                }
                WearLinkProtocol.CAP_SPO2 -> {
                    val pulled = spo2Pages.removeFirstOrNull() ?: WearOsSpo2Page(emptyList(), hasMore = false)
                    page(pulled.measurements, pulled.hasMore, cursor) { it.time }
                }
                WearLinkProtocol.CAP_SKIN_TEMPERATURE -> page(skinMinutes.filter { it.time.isAfter(since) }, hasMore = false, cursor) { it.time }
                // The entries pass has its own test (WearOsEntrySyncTest); here the watch holds none.
                WearLinkProtocol.CAP_ENTRIES -> page(emptyList<Any>(), hasMore = false, cursor) { Instant.EPOCH }
                // As are a run's dynamics and the ECGs (WearOsKeptSeriesSyncTest).
                WearLinkProtocol.CAP_RUN_DYNAMICS, WearLinkProtocol.CAP_PULSE_WAVE, WearLinkAlarmSamples.CAP -> page(emptyList<Any>(), hasMore = false, cursor) { Instant.EPOCH }
                WearLinkProtocol.CAP_ECG_TRACE, WearLinkProtocol.CAP_ECG -> page(emptyList<Any>(), hasMore = false, cursor) { Instant.EPOCH }
                else -> error("no such series: $series")
            }
            return page as WearOsSeriesPage<T>?
        }

        override suspend fun liveHeartRate(
            targetAddress: String?,
            targetName: String?,
            onSample: (WearOsHeartRateSample) -> Unit,
        ): Boolean = false

        override suspend fun pullWatchSettings(targetAddress: String?, targetName: String?): Map<String, String>? = null

        override suspend fun setWatchSetting(targetAddress: String?, targetName: String?, key: String, value: String): Boolean = false

        override suspend fun pullWorkouts(targetAddress: String?, targetName: String?, since: Instant): WearOsWorkoutPage? =
            WearOsWorkoutPage(watchWorkouts.toList(), hasMore = false)

        override suspend fun notifyPhoneActive(targetAddress: String?, targetName: String?, at: Instant): Boolean = false

        override suspend fun pushDays(targetAddress: String?, targetName: String?, days: List<DaySummary>): Boolean {
            pushedDays += days
            return true
        }

        override suspend fun pushNotifications(targetAddress: String?, targetName: String?, batch: WearOsNotificationBatch): Boolean = false
    }

    /** The days the sync handed the watch. */
    private val pushedDays = mutableListOf<DaySummary>()

    /** Every pull, by series key and the cursor it went out with. */
    private val asked = mutableListOf<Pair<String, String>>()

    private fun stepCursors(): List<String> = asked.filter { it.first == "st" }.map { it.second }

    /** A page whose cursor names its newest time; an empty one gives the cursor back, as the watch does. */
    private fun <V> page(values: List<V>, hasMore: Boolean, cursor: String, timeOf: (V) -> Instant): WearOsSeriesPage<V> =
        WearOsSeriesPage(values, values.maxOfOrNull(timeOf)?.let { "f.${it.toEpochMilli()}" } ?: cursor, hasMore)

    /** The time a cursor reads after: a time position's own, or the newest time of the page that gave it. */
    private fun sinceOf(cursor: String): Instant = Instant.ofEpochMilli(cursor.removePrefix("t").removePrefix("f.").toLong())

    /**
     * Health Connect's rule for a `clientRecordId`: a batch is refused whole
     * when one record is already there at the same or a higher version.
     */
    private val healthConnectVersions = mutableMapOf<String, Long>()
    private val insertCalls = mutableListOf<List<androidx.health.connect.client.records.Record>>()

    /** A record type whose write permission the user withheld. */
    private var refused: (androidx.health.connect.client.records.Record) -> Boolean = { false }

    /** True for the APK on older Android, which refuses a batch with a stored id; false for the platform, which takes it. */
    private var refusesStored = true

    /** The body weight the walking energy reads; null as for a profile without one. */
    private var weight: Double? = 70.0

    init {
        coEvery { healthConnect.grantedPermissions() } returns
            setOf(STEPS_WRITE, CALORIES_WRITE, EXERCISE_READ, WEIGHT_READ, RESTING_HR_READ, RESTING_HR_WRITE, SLEEP_WRITE)
        coEvery { healthConnect.readsOtherAppsDataNow() } returns true
        coEvery { healthConnect.readDayTotals(any(), any()) } returns emptyMap()
        coEvery { importRepository.insertImportedRecords(any()) } answers {
            val records = firstArg<List<androidx.health.connect.client.records.Record>>()
            if (records.any(refused)) throw SecurityException("Caller doesn't have the write permission")
            insertCalls += records
            val present = records.any { record ->
                val id = record.metadata.clientRecordId ?: return@any false
                (healthConnectVersions[id] ?: Long.MIN_VALUE) >= record.metadata.clientRecordVersion
            }
            if (present && refusesStored) throw IllegalStateException("clientRecordId already exists")
            records.forEach { record -> record.metadata.clientRecordId?.let { healthConnectVersions[it] = record.metadata.clientRecordVersion } }
        }
        // What the write path reads to diagnose a refusal: this app's own ids and versions.
        coEvery { importRepository.ownClientRecordVersions(any(), any(), any()) } answers { healthConnectVersions.toMap() }
        coEvery { importRepository.deleteImportedRecordsByClientIds(any(), any()) } answers {
            secondArg<List<String>>().forEach { healthConnectVersions.remove(it) }
        }
    }

    private val watchWorkouts = mutableListOf<WearOsWorkout>()

    private fun stepCounts(): Map<Instant, Long> =
        insertCalls.flatten().filterIsInstance<StepsRecord>().associate { it.startTime to it.count }

    private inline fun <reified T> insertedOf(): List<T> = insertCalls.flatten().filterIsInstance<T>()

    /** The user's breathing rate switch; off here, so a test that writes it says so. */
    private var writeBreathing = false

    /** Whether the watch's night is written beside another app's; the user's setting, on by default. */
    private var sleepBesideOthers = true

    /** The phone's clock; t0 unless a test moves it. */
    private var now = t0
    private val napStore = tech.mmarca.openwatch.devices.core.naps.NapCandidateStore(null)

    /** The wearer's yes (or no) for every nap [napDayMinutes] holds, given before the sync as an answer from the watch or the card. */
    private fun answerNaps(slept: Boolean) {
        WearOsSleepImport.napCandidates(napDayMinutes(), Instant.EPOCH).forEach { napStore.answer(WATCH.id, it.reason.nap.onset, it.reason.nap.end, slept, now) }
    }

    private fun service() = WearOsWatchSyncService(
        nodePort = nodePort,
        cursors = cursors,
        importRepository = importRepository,
        bleDeviceRepository = deviceRepository,
        healthConnect = healthConnect,
        linkStore = linkStore,
        weightKg = { weight },
        profile = { BodyProfile(weightKg = weight) },
        clock = { now },
        zone = { ZoneId.of("+02:00") },
        writeRespiratoryRate = { writeBreathing },
        writeSleepBesideOthers = { sleepBesideOthers },
        napStore = napStore,
    )

    private fun raw(time: Instant, movement: Float, heartRate: Float) =
        WearSleepMinutes.minute(time, movement, heartRate, zone)

    /** A night of 2026-10-08: still from 23:00 to 06:00 local, restless around it. */
    private fun nightMinutes(): List<WearSleepMinute> {
        val start = Instant.parse("2026-10-07T19:00:00Z")
        val onset = Instant.parse("2026-10-07T21:00:00Z")
        val wake = Instant.parse("2026-10-08T04:00:00Z")
        val end = Instant.parse("2026-10-08T06:00:00Z")
        return generateSequence(start) { it.plusSeconds(60) }.takeWhile { it.isBefore(end) }.mapIndexed { index, time ->
            if (time.isBefore(onset) || !time.isBefore(wake)) raw(time, 8f + (index * 5) % 8, 70f) else raw(time, 0f, 50f + (index % 40) / 10f)
        }.toList()
    }

    /** 2026-10-08 from 08:00 to 17:00 local, walking, with a still 45 minute nap from 10:00 at a pulse of 58. */
    private fun napDayMinutes(): List<WearSleepMinute> {
        val start = Instant.parse("2026-10-08T06:00:00Z")
        return List(9 * 60) { index ->
            val time = start.plusSeconds(60L * index)
            if (index in 120 until 165) raw(time, 0f, 58f + (index * 7) % 3 * 0.4f) else raw(time, 9f + (index * 5) % 7, 74f + (index * 7) % 5 - 2)
        }
    }


    private fun samples(vararg offsetsSeconds: Long) =
        offsetsSeconds.map { WearOsHeartRateSample(t0.plusSeconds(it), 70) }

    @Test
    fun `pages are written one by one and the cursor follows the newest sample`() = runTest {
        pages += WearOsHeartRatePage(samples(0, 10, 20), hasMore = true)
        pages += WearOsHeartRatePage(samples(30, 40), hasMore = false)
        val progress = mutableListOf<DeviceSyncProgress>()

        val result = service().sync(WATCH, SyncTrigger.REQUESTED) { progress += it }

        assertEquals(synced(samples = 5), result)
        // The first pull starts at the epoch; the second at the first page's newest sample.
        assertEquals(listOf(Instant.EPOCH, t0.plusSeconds(20)), pullsSince)
        assertEquals(t0.plusSeconds(40), cursors.heartRateCursor(WATCH.id))
        coVerify(exactly = 2) { importRepository.insertImportedRecords(any()) }
        coVerify(exactly = 1) { deviceRepository.markSynced(WATCH.id, any()) }
        assertEquals(DeviceSyncPhase.HANDSHAKE, progress.first().phase)
        // The run's end is its result, not a tick: the last tick is a page, counted as one.
        assertEquals(DeviceSyncPhase.DOWNLOADING to ProgressUnit.PAGES, progress.last().phase to progress.last().unit)
    }

    @Test
    fun `a spent budget ends the run after the series it finished, and says more remains`() = runTest {
        pages += WearOsHeartRatePage(samples(0, 10), hasMore = false)
        watchSteps += List(3) { WearOsStepMinute(t0.plusSeconds(60L * it), 10) }

        val result = withContext(SyncBudget(deadlineMillis = 0, elapsedMillis = { 1 })) {
            service().sync(WATCH, SyncTrigger.REQUESTED, null)
        }

        assertEquals(synced(samples = 2, moreRemains = true), result)
        assertEquals(t0.plusSeconds(10), cursors.heartRateCursor(WATCH.id))
        // The steps wait for the continuation, and a cut-short run is not stamped as a sync.
        assertTrue(stepPullsSince.isEmpty())
        coVerify(exactly = 0) { deviceRepository.markSynced(any(), any()) }
    }

    @Test
    fun `step minutes are pulled page by page, each from the watch's cursor`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += List(5) { WearOsStepMinute(t0.plusSeconds(60L * it), 10 + it) }

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(stepMinutes = 5), result)
        assertEquals(listOf("t0", "s.2", "s.4"), stepCursors())
        assertEquals(t0.plusSeconds(240), cursors.stepsCursor(WATCH.id))
        assertEquals((0..4).associate { t0.plusSeconds(60L * it) to 10L + it }, stepCounts())
        assertEquals((0..4).map { 10.0 + it }, insertedOf<androidx.health.connect.client.records.StepsCadenceRecord>().map { it.samples.single().rate })
    }

    @Test
    fun `a minute the watch rewrote comes again by its cursor, and one that grew replaces its record`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += listOf(WearOsStepMinute(t0, 40), WearOsStepMinute(t0.plusSeconds(60), 12))
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // Late steps for the cursor minute, and a new minute.
        watchSteps[1] = WearOsStepMinute(t0.plusSeconds(60), 30)
        watchSteps += WearOsStepMinute(t0.plusSeconds(120), 7)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        insertCalls.clear()
        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // After the last row the first sync read, not its minute again.
        assertEquals(listOf("t0", "s.2"), stepCursors())
        assertEquals(synced(stepMinutes = 2), result)
        assertEquals(mapOf(t0.plusSeconds(60) to 30L, t0.plusSeconds(120) to 7L), stepCounts())
    }

    @Test
    fun `the first steps pull after a time cursor hands over at the cursor's minute, which may have grown`() = runTest {
        cursors.setStepsCursor(WATCH.id, t0.plusSeconds(60))
        healthConnectVersions[WearOsStepsImport.clientRecordId(t0)] = 40L
        healthConnectVersions[WearOsStepsImport.clientRecordId(t0.plusSeconds(60))] = 12L
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += listOf(WearOsStepMinute(t0, 40), WearOsStepMinute(t0.plusSeconds(60), 30), WearOsStepMinute(t0.plusSeconds(120), 7))

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals("t${t0.plusSeconds(60).toEpochMilli() - 1}", stepCursors().first())
        // The minute before the cursor is not asked for again; the cursor's own grew and is replaced.
        assertEquals(mapOf(t0.plusSeconds(60) to 30L, t0.plusSeconds(120) to 7L), stepCounts())
        assertEquals(synced(stepMinutes = 2), result)
        assertEquals("s.3", cursors.seriesCursor(WATCH.id, "st"))
    }

    @Test
    fun `an unchanged cursor minute is read as stored and not written again`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 40)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        watchSteps += listOf(WearOsStepMinute(t0.plusSeconds(60), 5), WearOsStepMinute(t0.plusSeconds(120), 6))
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        insertCalls.clear()
        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // The read says the cursor minute is there at its count: neither it nor its cadence and energy
        // is tried again, and no record is tried twice.
        assertEquals(listOf(t0.plusSeconds(60), t0.plusSeconds(120)), insertedOf<StepsRecord>().map { it.startTime })
        val tried = insertCalls.flatten()
        assertTrue(tried.none { it.metadata.clientRecordId!!.endsWith("_${t0.toEpochMilli()}") })
        assertEquals(tried.size, tried.map { it.metadata.clientRecordId }.distinct().size)
        assertEquals(synced(stepMinutes = 2), result)
    }

    @Test
    fun `on the platform an unchanged minute is not written again, nor are its estimates`() = runTest {
        // Android 14 and newer take a stored id without a word, so only the read tells what changed.
        refusesStored = false
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 40)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        watchSteps += WearOsStepMinute(t0.plusSeconds(60), 5)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        insertCalls.clear()
        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(listOf(t0.plusSeconds(60)), insertedOf<StepsRecord>().map { it.startTime })
        assertTrue(insertedOf<StepsCadenceRecord>().none { it.startTime == t0 })
        assertTrue(insertedOf<ActiveCaloriesBurnedRecord>().none { it.startTime == t0 })
        assertEquals(synced(stepMinutes = 1), result)
    }

    @Test
    fun `a sync that stopped after the steps writes their cadence the next time`() = runTest {
        // The steps went out, then the process died before the cadence and the cursor.
        healthConnectVersions[WearOsStepsImport.clientRecordId(t0)] = 12L
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 12)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(listOf(t0), insertedOf<StepsCadenceRecord>().map { it.startTime })
    }

    @Test
    fun `a failing estimate write neither fails the sync nor keeps sleep from syncing`() = runTest {
        refused = { it is StepsCadenceRecord || it is ActiveCaloriesBurnedRecord }
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)
        sleepPages += WearOsSleepMinutePage(nightMinutes(), hasMore = false)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(stepMinutes = 1, nights = 1), result)
        assertEquals(t0, cursors.stepsCursor(WATCH.id))
    }

    @Test
    fun `walking energy comes with the steps, from a cadence above rest`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += listOf(WearOsStepMinute(t0, 40), WearOsStepMinute(t0.plusSeconds(60), 12))

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // 40 steps a minute costs a little more than rest; 12 does not.
        assertEquals(1, insertedOf<ActiveCaloriesBurnedRecord>().size)
    }

    @Test
    fun `no body weight writes no walking energy`() = runTest {
        weight = null
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(stepMinutes = 1, skipped = setOf(SkippedSeries(HealthSeries.WALKING_ENERGY, SkipReason.NO_BODY_WEIGHT))), result)
        assertEquals(1, insertedOf<StepsRecord>().size)
        assertTrue(insertedOf<ActiveCaloriesBurnedRecord>().isEmpty())
    }

    @Test
    fun `no weight and no grant to read one asks for the grant`() = runTest {
        weight = null
        coEvery { healthConnect.grantedPermissions() } returns setOf(STEPS_WRITE, CALORIES_WRITE, EXERCISE_READ)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(
            synced(stepMinutes = 1, skipped = setOf(SkippedSeries(HealthSeries.WALKING_ENERGY, SkipReason.NO_BODY_WEIGHT, setOf(WEIGHT_READ)))),
            result,
        )
    }

    @Test
    fun `no minute above rest neither reads the weight nor asks for one`() = runTest {
        var weightReads = 0
        val counting = WearOsWatchSyncService(
            nodePort = nodePort,
            cursors = cursors,
            importRepository = importRepository,
            bleDeviceRepository = deviceRepository,
                healthConnect = healthConnect,
            linkStore = linkStore,
            weightKg = { weightReads++; null },
            clock = { t0 },
            zone = { ZoneId.of("+02:00") },
            // The profile sent to the watch for its workout figures is read on its own; this counts the walking energy's.
            profile = { BodyProfile() },
        )
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 12)

        val result = counting.sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(stepMinutes = 1), result)
        assertEquals(0, weightReads)
    }

    @Test
    fun `a withheld walking energy grant is not tried, and the result names it so the card can ask`() = runTest {
        coEvery { healthConnect.grantedPermissions() } returns setOf(STEPS_WRITE, EXERCISE_READ)
        refused = { it is ActiveCaloriesBurnedRecord }
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(stepMinutes = 1, skipped = setOf(SkippedSeries(HealthSeries.WALKING_ENERGY, SkipReason.PERMISSION, setOf(CALORIES_WRITE)))), result)
        assertEquals(1, insertedOf<StepsCadenceRecord>().size)
    }

    @Test
    fun `every sync that still has no weight for its walking minutes says so`() = runTest {
        weight = null
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        watchSteps += WearOsStepMinute(t0.plusSeconds(60), 110)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue((result as DeviceSyncResult.Succeeded).skipped.any { it.reason == SkipReason.NO_BODY_WEIGHT })
    }

    @Test
    fun `the watch gets this morning's skin variation as the phone keeps its nights`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        val nights = listOf("2026-10-02" to 33.0, "2026-10-03" to 33.5, "2026-10-04" to 34.0, "2026-10-06" to 33.2).map { (date, celsius) ->
            WearOsSkinTemperatureImport.NightMedian(LocalDate.parse(date), celsius, minutes = 300)
        }
        cursors.setSkinNightMedians(WATCH.id, nights)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // t0's morning, the 7th, ends the night of the 6th: 33.2 against the other nights' 33.5.
        assertEquals(-30, pushedDays.last().skinDelta100)
    }

    @Test
    fun `the watch gets the week's days after the workouts, and none from a background sync blind to other apps`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        coEvery { healthConnect.readDayTotals(any(), any()) } returns mapOf(LocalDate.of(2026, 10, 7) to DayTotals(activeKcal = 312.4))

        assertEquals(synced(), service().sync(WATCH, SyncTrigger.REQUESTED, null))
        assertEquals((20_727L..20_733L).toList(), pushedDays.map { it.epochDay })
        assertEquals(312, pushedDays.last().activeKcal)
        assertEquals(WearLinkProtocol.CAP_ECG, asked.last().first)

        pushedDays.clear()
        coEvery { healthConnect.readsOtherAppsDataNow() } returns false
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        assertEquals(synced(), service().sync(WATCH, SyncTrigger.BACKGROUND, null))
        assertTrue(pushedDays.isEmpty())
    }

    @Test
    fun `a background sync that cannot see other apps' sessions writes no walking energy`() = runTest {
        coEvery { healthConnect.readsOtherAppsDataNow() } returns false
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // Steps go out; no energy, and no claim that the weight is missing.
        assertEquals(synced(stepMinutes = 1), result)
        assertTrue(insertedOf<ActiveCaloriesBurnedRecord>().isEmpty())
    }

    @Test
    fun `without the exercise read grant no walking energy is written`() = runTest {
        coEvery { healthConnect.grantedPermissions() } returns setOf(STEPS_WRITE, CALORIES_WRITE)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(stepMinutes = 1, skipped = setOf(SkippedSeries(HealthSeries.WALKING_ENERGY, SkipReason.PERMISSION, setOf(EXERCISE_READ)))), result)
        assertTrue(insertedOf<ActiveCaloriesBurnedRecord>().isEmpty())
        // The minute was written all the same: the next sync asks after it.
        assertEquals(t0, cursors.stepsCursor(WATCH.id))
        assertEquals(listOf("t0", "s.1"), stepCursors())
    }

    @Test
    fun `a sync that moves to the background before its session read writes no walking energy`() = runTest {
        // In the foreground when the steps phase starts, gone by the time the sessions are read.
        coEvery { healthConnect.readsOtherAppsDataNow() } returnsMany listOf(true, false)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<ActiveCaloriesBurnedRecord>().isEmpty())
    }

    @Test
    fun `exercise sessions that cannot be read write no walking energy`() = runTest {
        coEvery { healthConnect.readExerciseSessionRanges(any(), any()) } throws IllegalStateException("busy")
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<ActiveCaloriesBurnedRecord>().isEmpty())
    }

    @Test
    fun `the cursor minute and the new ones share one read of the exercise sessions`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        watchSteps[0] = WearOsStepMinute(t0, 120)
        watchSteps += WearOsStepMinute(t0.plusSeconds(60), 110)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // One read per sync, though the second writes the cursor minute and the new one apart.
        coVerify(exactly = 2) { healthConnect.readExerciseSessionRanges(any(), any()) }
    }

    @Test
    fun `a withheld energy grant is not asked for when no minute would have used it`() = runTest {
        coEvery { healthConnect.grantedPermissions() } returns setOf(STEPS_WRITE)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 12)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(stepMinutes = 1), result)
    }

    @Test
    fun `without the grant to write steps, the steps stay on the watch and sleep still syncs`() = runTest {
        coEvery { healthConnect.grantedPermissions() } returns setOf(RESTING_HR_READ, RESTING_HR_WRITE, SLEEP_WRITE)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 40)
        sleepPages += WearOsSleepMinutePage(nightMinutes(), hasMore = false)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(
            synced(nights = 1, skipped = setOf(SkippedSeries(HealthSeries.STEPS, SkipReason.PERMISSION, setOf(STEPS_WRITE)))),
            result,
        )
        assertEquals(emptyList<Instant>(), stepPullsSince)
        assertEquals(Instant.EPOCH, cursors.stepsCursor(WATCH.id))
    }

    /** An hour of skin minutes at [celsius] from 23:00 local on the night [daysBefore] days before t0's. */
    private fun skinNight(daysBefore: Long, celsius: Double, from: Duration = Duration.ZERO, length: Int = 60): List<WearOsSkinMinute> {
        val start = Instant.parse("2026-10-06T21:00:00Z").minus(Duration.ofDays(daysBefore)).plus(from)
        return List(length) { WearOsSkinMinute(start.plusSeconds(60L * it), celsius) }
    }

    private fun skinSyncWith(vararg granted: String) {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        every { healthConnect.isSkinTemperatureAvailable() } returns true
        coEvery { healthConnect.grantedPermissions() } returns granted.toSet()
        coEvery { healthConnect.readsOtherAppsDataNow() } returns true
    }

    private val skinBaselineForming = SkippedSeries(HealthSeries.SKIN_TEMPERATURE, SkipReason.NO_BASELINE)

    private val skinWithheld =
        SkippedSeries(HealthSeries.SKIN_TEMPERATURE, SkipReason.PERMISSION, setOf(WearOsSkinTemperatureImport.writePermission))

    @Test
    fun `skin temperature nights before the baseline need no grant, are not written and still build it`() = runTest {
        skinSyncWith()
        skinMinutes += skinNight(3, 34.0) + skinNight(2, 34.1) + skinNight(1, 34.2)

        val first = service().sync(WATCH, SyncTrigger.REQUESTED, null) as DeviceSyncResult.Succeeded

        assertTrue(insertedOf<SkinTemperatureRecord>().isEmpty())
        assertTrue(skinBaselineForming in first.skipped)
        assertFalse(skinWithheld in first.skipped)
        assertEquals(3, cursors.skinNightMedians(WATCH.id).size)
        assertEquals(skinNight(1, 34.2).last().time, cursors.skinCursor(WATCH.id))

        // The next sync has the grant and a fourth night: written against the three stored medians.
        skinSyncWith(WearOsSkinTemperatureImport.writePermission)
        skinMinutes += skinNight(0, 34.3)

        val second = service().sync(WATCH, SyncTrigger.REQUESTED, null) as DeviceSyncResult.Succeeded

        val record = insertedOf<SkinTemperatureRecord>().single()
        assertEquals(skinNight(0, 34.3).first().time, record.startTime)
        assertEquals(34.1, record.baseline!!.inCelsius, 1e-9)
        assertFalse(skinBaselineForming in second.skipped)
        assertEquals(4, cursors.skinNightMedians(WATCH.id).size)
        assertEquals(skinNight(0, 34.3).last().time, cursors.skinCursor(WATCH.id))
    }

    @Test
    fun `a night's skin temperature counts only while asleep, not the bedtime schedule before it`() = runTest {
        skinSyncWith(WearOsSkinTemperatureImport.writePermission, HealthPermission.getReadPermission(SleepSessionRecord::class))
        val earlier = listOf("2026-10-01", "2026-10-02", "2026-10-03").map {
            WearOsSkinTemperatureImport.NightMedian(LocalDate.parse(it), 34.0, minutes = 60)
        }
        cursors.setSkinNightMedians(WATCH.id, earlier)
        // Bedtime mode from 23:00 local, four hours of minutes; asleep from 00:30 on.
        val night = skinNight(1, 34.4, length = 240)
        skinMinutes += night
        val asleepFrom = night.first().time.plus(Duration.ofMinutes(90))
        sleepSessionsAsHealthConnectFilters(
            mockk {
                every { startTime } returns asleepFrom
                every { endTime } returns night.last().time.plus(Duration.ofHours(2))
                every { metadata } returns Metadata.manualEntry(clientRecordId = "other_sleep_1")
                every { stages } returns emptyList()
            },
        )

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val record = insertedOf<SkinTemperatureRecord>().single()
        assertEquals(asleepFrom, record.startTime)
        assertEquals(150, cursors.skinNightMedians(WATCH.id).last().minutes)
        // The whole run was handled: the awake part is not pulled again.
        assertEquals(night.last().time, cursors.skinCursor(WATCH.id))
    }

    /** Health Connect answers a time range with the sessions inside it, not every one overlapping it. */
    private fun sleepSessionsAsHealthConnectFilters(vararg sessions: SleepSessionRecord) {
        coEvery { healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, any(), any(), any()) } coAnswers {
            val from = secondArg<Instant>()
            val to = thirdArg<Instant>()
            val inside = sessions.filter { it.startTime >= from && it.endTime <= to }
            if (inside.isNotEmpty()) arg<suspend (List<androidx.health.connect.client.records.Record>) -> Unit>(3).invoke(inside)
        }
    }

    @Test
    fun `a night's late skin minutes still find the session that began the evening before`() = runTest {
        skinSyncWith(WearOsSkinTemperatureImport.writePermission, HealthPermission.getReadPermission(SleepSessionRecord::class))
        val earlier = listOf("2026-10-01", "2026-10-02", "2026-10-03").map {
            WearOsSkinTemperatureImport.NightMedian(LocalDate.parse(it), 34.0, minutes = 60)
        }
        cursors.setSkinNightMedians(WATCH.id, earlier)
        // The run the phone pulls now starts at 03:00; the night's session began at 23:30, ends at 05:00.
        val run = skinNight(1, 34.4, from = Duration.ofHours(4), length = 180)
        skinMinutes += run
        val asleepUntil = run.first().time.plus(Duration.ofHours(2))
        sleepSessionsAsHealthConnectFilters(
            mockk {
                every { startTime } returns run.first().time.minus(Duration.ofMinutes(210))
                every { endTime } returns asleepUntil
                every { metadata } returns Metadata.manualEntry(clientRecordId = "other_sleep_1")
                every { stages } returns emptyList()
            },
        )

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val record = insertedOf<SkinTemperatureRecord>().single()
        // The last minute asleep starts a minute before the session ends and stands for that minute.
        assertEquals(asleepUntil, record.endTime)
        assertEquals(120, cursors.skinNightMedians(WATCH.id).last().minutes)
    }

    private val sleepRead = HealthPermission.getReadPermission(SleepSessionRecord::class)

    private fun skinBaseline() = cursors.setSkinNightMedians(
        WATCH.id,
        listOf("2026-10-01", "2026-10-02", "2026-10-03").map { WearOsSkinTemperatureImport.NightMedian(LocalDate.parse(it), 34.0, minutes = 60) },
    )

    private fun session(from: Instant, to: Instant) = mockk<SleepSessionRecord> {
        every { startTime } returns from
        every { endTime } returns to
        every { metadata } returns Metadata.manualEntry(clientRecordId = "other_sleep_2")
        every { stages } returns emptyList()
    }

    @Test
    fun `a night's skin temperature waits for its sleep session while the night may still bring one`() = runTest {
        skinSyncWith(WearOsSkinTemperatureImport.writePermission, sleepRead)
        skinBaseline()
        // 23:00 to 00:00 local, synced at 06:00, before any app has written the night's session.
        now = t0.minus(Duration.ofHours(6))
        val night = skinNight(0, 34.4)
        skinMinutes += night
        sleepSessionsAsHealthConnectFilters()
        val before = cursors.skinCursor(WATCH.id)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<SkinTemperatureRecord>().isEmpty())
        assertEquals(before, cursors.skinCursor(WATCH.id))

        // The session comes: asleep from 23:20.
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepSessionsAsHealthConnectFilters(session(night.first().time.plus(Duration.ofMinutes(20)), night.last().time.plus(Duration.ofHours(6))))
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(night.first().time.plus(Duration.ofMinutes(20)), insertedOf<SkinTemperatureRecord>().single().startTime)
        assertEquals(night.last().time, cursors.skinCursor(WATCH.id))
    }

    @Test
    fun `a background sync that sees only this app's sessions leaves the skin night for later`() = runTest {
        skinSyncWith(WearOsSkinTemperatureImport.writePermission, sleepRead)
        coEvery { healthConnect.readsOtherAppsDataNow() } returns false
        skinBaseline()
        skinMinutes += skinNight(1, 34.4)
        val before = cursors.skinCursor(WATCH.id)

        service().sync(WATCH, SyncTrigger.BACKGROUND, null)

        assertTrue(insertedOf<SkinTemperatureRecord>().isEmpty())
        assertEquals(before, cursors.skinCursor(WATCH.id))
    }

    @Test
    fun `a sleep session read that fails skips the skin night and the rest of the sync goes on`() = runTest {
        skinSyncWith(WearOsSkinTemperatureImport.writePermission, sleepRead)
        skinBaseline()
        skinMinutes += skinNight(1, 34.4)
        coEvery { healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, any(), any(), any()) } throws java.io.IOException("rate limited")
        val before = cursors.skinCursor(WATCH.id)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(result is DeviceSyncResult.Succeeded)
        assertTrue(insertedOf<SkinTemperatureRecord>().isEmpty())
        assertEquals(before, cursors.skinCursor(WATCH.id))
        // The pulls after it still came.
        assertEquals(WearLinkProtocol.CAP_ECG, asked.last().first)
    }

    @Test
    fun `a first night the tracker dropped out of is one night, not its own baseline`() = runTest {
        skinSyncWith(WearOsSkinTemperatureImport.writePermission)
        // Four runs of 40 minutes, an hour apart: one night, cut by the gaps.
        skinMinutes += (0L until 4L).flatMap { skinNight(1, 34.0 + it * 0.1, from = Duration.ofMinutes(100 * it), length = 40) }

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<SkinTemperatureRecord>().isEmpty())
        assertEquals(1, cursors.skinNightMedians(WATCH.id).size)
    }

    @Test
    fun `a night that arrives in two syncs is one night, its median taken over both parts`() = runTest {
        skinSyncWith()
        // The night's first hour, synced on its own.
        skinMinutes += skinNight(1, 34.0)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val tonight = LocalDate.parse("2026-10-05")
        assertEquals(listOf(WearOsSkinTemperatureImport.NightMedian(tonight, 34.0, minutes = 60)), cursors.skinNightMedians(WATCH.id))

        // The rest of it, three hours from 01:00, which the watch handed over after that sync.
        skinSyncWith()
        val rest = skinNight(1, 34.4, from = Duration.ofMinutes(120), length = 180)
        skinMinutes += rest

        val second = service().sync(WATCH, SyncTrigger.REQUESTED, null) as DeviceSyncResult.Succeeded

        assertTrue(insertedOf<SkinTemperatureRecord>().isEmpty())
        assertTrue(skinBaselineForming in second.skipped)
        val night = cursors.skinNightMedians(WATCH.id).single()
        assertEquals(tonight, night.night)
        assertEquals(240, night.minutes)
        assertEquals(34.3, night.celsius, 1e-9)
        assertEquals(rest.last().time, cursors.skinCursor(WATCH.id))
    }

    @Test
    fun `a later part of a night the baseline knows is written against the other nights and counted into its median`() = runTest {
        skinSyncWith(WearOsSkinTemperatureImport.writePermission)
        val tonight = LocalDate.parse("2026-10-05")
        val earlier = listOf("2026-10-01", "2026-10-02", "2026-10-03").map {
            WearOsSkinTemperatureImport.NightMedian(LocalDate.parse(it), 34.0, minutes = 60)
        }
        // The night's first hour came with an earlier sync.
        cursors.setSkinNightMedians(WATCH.id, earlier + WearOsSkinTemperatureImport.NightMedian(tonight, 34.2, minutes = 60))
        cursors.setSkinCursor(WATCH.id, skinNight(1, 34.2).last().time)
        val rest = skinNight(1, 34.6, from = Duration.ofMinutes(120))
        skinMinutes += skinNight(1, 34.2) + rest

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val record = insertedOf<SkinTemperatureRecord>().single()
        assertEquals(rest.first().time, record.startTime)
        assertEquals(34.0, record.baseline!!.inCelsius, 1e-9)
        val nights = cursors.skinNightMedians(WATCH.id)
        assertEquals(earlier, nights.take(3))
        assertEquals(tonight, nights.last().night)
        assertEquals(120, nights.last().minutes)
        assertEquals(34.4, nights.last().celsius, 1e-9)
    }

    @Test
    fun `a skin temperature night that needs the missing grant stays on the watch`() = runTest {
        skinSyncWith()
        val earlier = listOf("2026-10-01", "2026-10-02", "2026-10-03").map {
            WearOsSkinTemperatureImport.NightMedian(LocalDate.parse(it), 34.0)
        }
        cursors.setSkinNightMedians(WATCH.id, earlier)
        skinMinutes += skinNight(1, 34.2)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null) as DeviceSyncResult.Succeeded

        assertTrue(insertedOf<SkinTemperatureRecord>().isEmpty())
        assertTrue(skinWithheld in result.skipped)
        assertFalse(skinBaselineForming in result.skipped)
        assertEquals(earlier, cursors.skinNightMedians(WATCH.id))
        assertEquals(Instant.EPOCH, cursors.skinCursor(WATCH.id))
    }

    @Test
    fun `a watch that is no longer paired during the step pull fails the sync`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        stepsNotPaired = true

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(SyncFailure.Described(R.string.settings_watch_wearos_bt_not_paired), (result as DeviceSyncResult.Failed).failure)
        assertEquals(Instant.EPOCH, cursors.stepsCursor(WATCH.id))
    }

    @Test
    fun `a watch that stops answering after steps were written says so`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 40)
        sleepPullFailure = WearOsLinkFailure.NoAnswer()

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(SyncFailure.Interrupted, (result as DeviceSyncResult.Failed).failure)
    }

    @Test
    fun `floors climbed with steps are written, an elevator ride is not, and the next pull starts at the watch's cursor`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 40)
        ascentPages += WearOsAscentPage(
            listOf(WearOsAscentMinute(t0, 6.0), WearOsAscentMinute(t0.plusSeconds(600), 15.0)),
            hasMore = false,
        )

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(listOf(2.0), insertedOf<androidx.health.connect.client.records.FloorsClimbedRecord>().map { it.floors })
        assertEquals(
            listOf(6.0),
            insertedOf<androidx.health.connect.client.records.ElevationGainedRecord>().map { it.elevation.inMeters },
        )
        assertEquals(t0.plusSeconds(600), cursors.ascentCursor(WATCH.id))

        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals("f.${t0.plusSeconds(600).toEpochMilli()}", asked.last { it.first == "as" }.second)
    }

    @Test
    fun `the floors read the steps of minutes this sync did not pull, without writing them again`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += List(3) { WearOsStepMinute(t0.plusSeconds(60L * it), 40) }
        ascentPages += WearOsAscentPage(listOf(WearOsAscentMinute(t0, 3.0)), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)
        // Steps reached t0 + 2 min, floors only t0.

        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        ascentPages += WearOsAscentPage(listOf(WearOsAscentMinute(t0.plusSeconds(60), 6.0)), hasMore = false)
        insertCalls.clear()
        stepPullsSince.clear()
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // No step changed, so the steps pull brought none; a window from the climb's minute before brings them.
        assertEquals(listOf(t0.minusMillis(1)), stepPullsSince)
        assertEquals(emptyList<Instant>(), insertedOf<StepsRecord>().map { it.startTime })
        assertEquals(listOf(2.0), insertedOf<androidx.health.connect.client.records.FloorsClimbedRecord>().map { it.floors })
    }

    @Test
    fun `without the grant to write steps, floors stay on the watch too`() = runTest {
        coEvery { healthConnect.grantedPermissions() } returns emptySet()
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        ascentPages += WearOsAscentPage(listOf(WearOsAscentMinute(t0, 3.0)), hasMore = false)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(emptyList<Instant>(), ascentPullsSince)
        assertEquals(Instant.EPOCH, cursors.ascentCursor(WATCH.id))
    }

    @Test
    fun `a night of minutes becomes one sleep session and moves the sleep cursor`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        val minutes = nightMinutes()
        sleepPages += WearOsSleepMinutePage(minutes, hasMore = false)
        val written = slot<List<androidx.health.connect.client.records.Record>>()
        coEvery { importRepository.insertImportedRecords(capture(written)) } returns Unit

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(nights = 1), result)
        assertEquals(listOf(Instant.EPOCH), sleepPullsSince)
        val session = written.captured.single() as SleepSessionRecord
        assertEquals("wearos_sleep_est_2026-10-08", session.metadata.clientRecordId)
        assertEquals(minutes.last().time, cursors.sleepCursor(WATCH.id))
    }

    @Test
    fun `without the grant to write sleep the night stays out and its resting heart rate and the rest still sync`() = runTest {
        coEvery { healthConnect.grantedPermissions() } returns
            setOf(STEPS_WRITE, CALORIES_WRITE, EXERCISE_READ, WEIGHT_READ, RESTING_HR_READ, RESTING_HR_WRITE)
        val minutes = nightMinutes()

        val result = syncNight(minutes)

        assertEquals(
            synced(skipped = setOf(SkippedSeries(HealthSeries.RECORDS, SkipReason.PERMISSION, setOf(SLEEP_WRITE)))),
            result,
        )
        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        assertEquals("wearos_rhr_est_2026-10-08", insertedOf<RestingHeartRateRecord>().single().metadata.clientRecordId)
        // The night's HRV comes after sleep; a refused sleep write used to end the sync before it (OpenWatch#152).
        assertTrue(asked.any { it.first == WearLinkProtocol.CAP_HRV })
        assertEquals(minutes.last().time, cursors.sleepCursor(WATCH.id))
    }

    @Test
    fun `a sleep write refused after the grant check is the same as a missing grant`() = runTest {
        refused = { it is SleepSessionRecord }

        val result = syncNight()

        assertEquals(
            synced(skipped = setOf(SkippedSeries(HealthSeries.RECORDS, SkipReason.PERMISSION, setOf(SLEEP_WRITE)))),
            result,
        )
        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        assertTrue(asked.any { it.first == WearLinkProtocol.CAP_HRV })
    }

    @Test
    fun `the next sleep pull restarts at the night's window so the night is re-estimated whole`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        cursors.setSleepCursor(WATCH.id, Instant.parse("2026-10-08T01:00:00Z"))

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // 18:00 local the evening before, in +02:00, one millisecond earlier for the exclusive "since".
        assertEquals(listOf(Instant.parse("2026-10-07T16:00:00Z").minusMillis(1)), sleepPullsSince)
    }

    @Test
    fun `a night that already holds a session from elsewhere is left alone when the user chose so`() = runTest {
        sleepBesideOthers = false
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(nightMinutes(), hasMore = false)
        val foreign = mockk<SleepSessionRecord> {
            every { metadata } returns Metadata.manualEntry(clientRecordId = "samsung_sleep_1")
        }
        coEvery { healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, any(), any(), any()) } coAnswers {
            arg<suspend (List<androidx.health.connect.client.records.Record>) -> Unit>(3).invoke(listOf(foreign))
        }

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(), result)
        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        // The vendor's session says nothing about the resting heart rate.
        assertEquals(1, insertedOf<RestingHeartRateRecord>().size)
        assertEquals(nightMinutes().last().time, cursors.sleepCursor(WATCH.id))
    }

    @Test
    fun `by default the night is written beside another app's, and Health Connect's priority decides`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(nightMinutes(), hasMore = false)
        val foreign = mockk<SleepSessionRecord> {
            every { metadata } returns Metadata.manualEntry(clientRecordId = "samsung_sleep_1")
        }
        coEvery { healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, any(), any(), any()) } coAnswers {
            arg<suspend (List<androidx.health.connect.client.records.Record>) -> Unit>(3).invoke(listOf(foreign))
        }

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(1, insertedOf<SleepSessionRecord>().size)
    }

    @Test
    fun `a nap becomes its own session under its onset's id`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        answerNaps(true)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(), result)
        val session = insertedOf<SleepSessionRecord>().single()
        assertTrue(session.metadata.clientRecordId!!.startsWith("wearos_nap_"))
        assertEquals(session.startTime.toEpochMilli().toString(), session.metadata.clientRecordId!!.removePrefix("wearos_nap_"))
        assertTrue(session.startTime.isBefore(Instant.parse("2026-10-08T08:20:00Z")))
        assertTrue(insertedOf<RestingHeartRateRecord>().isEmpty())
    }

    @Test
    fun `a nap nobody confirmed is written nowhere, and one an older version wrote is removed`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        holdSleepSessions("wearos_nap_1")

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        assertEquals(1, napStore.open(now).size)
        coVerify { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, listOf("wearos_nap_1")) }
    }

    @Test
    fun `a nap the wearer said no to is written nowhere`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        answerNaps(false)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        assertTrue(napStore.candidates.value.isEmpty())
    }

    @Test
    fun `a nap answered yes between two syncs is written by the next one`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)
        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())

        answerNaps(true)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(1, insertedOf<SleepSessionRecord>().size)
    }

    @Test
    fun `a nap whose time already holds a session from elsewhere is left alone when the user chose so`() = runTest {
        sleepBesideOthers = false
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        answerNaps(true)
        val foreign = mockk<SleepSessionRecord> {
            every { metadata } returns Metadata.manualEntry(clientRecordId = "samsung_sleep_1")
        }
        coEvery { healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, any(), any(), any()) } coAnswers {
            arg<suspend (List<androidx.health.connect.client.records.Record>) -> Unit>(3).invoke(listOf(foreign))
        }

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
    }

    /** The sleep sessions Health Connect holds in any window read, by `clientRecordId`. */
    private fun holdSleepSessions(vararg clientIds: String) {
        val held = clientIds.map { id ->
            mockk<SleepSessionRecord> { every { metadata } returns Metadata.manualEntry(clientRecordId = id) }
        }
        coEvery { healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, any(), any(), any()) } coAnswers {
            arg<suspend (List<androidx.health.connect.client.records.Record>) -> Unit>(3).invoke(held)
        }
    }

    @Test
    fun `with the switch off our night gives way once another app has saved its own`() = runTest {
        // An overnight sync wrote ours; Sleep as Android saved the night in the morning (OpenWatch#152).
        sleepBesideOthers = false
        holdSleepSessions("sleep_as_android_1", "wearos_sleep_est_2026-10-08")

        val result = syncNight()

        assertEquals(synced(), result)
        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        coVerify { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, listOf("wearos_sleep_est_2026-10-08")) }
    }

    @Test
    fun `with the switch off another app's night with none of ours deletes nothing`() = runTest {
        sleepBesideOthers = false
        holdSleepSessions("sleep_as_android_1")

        syncNight()

        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        coVerify(exactly = 0) {
            importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, match { it.isNotEmpty() })
        }
    }

    @Test
    fun `with the switch off our nap gives way to another app's session`() = runTest {
        sleepBesideOthers = false
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        answerNaps(true)
        holdSleepSessions("samsung_sleep_1", "wearos_nap_1")

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        coVerify { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, listOf("wearos_nap_1")) }
    }

    @Test
    fun `with the switch off our nap gives way and another watch's nap stays`() = runTest {
        sleepBesideOthers = false
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        answerNaps(true)
        holdSleepSessions("samsung_sleep_1", "wearos_nap_1", "wearos_nap_1@ab12cd34")

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        coVerify { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, listOf("wearos_nap_1")) }
        coVerify(exactly = 0) {
            importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, match { "wearos_nap_1@ab12cd34" in it })
        }
    }

    @Test
    fun `with the switch off a background sync blind to other apps writes no session, and the rest syncs`() = runTest {
        // It would see only ours, and put back the estimate a foreground sync removed for Sleep as Android's night (#153).
        sleepBesideOthers = false
        coEvery { healthConnect.readsOtherAppsDataNow() } returns false
        val minutes = nightMinutes() + napDayMinutes()

        val result = syncNight(minutes)

        assertEquals(synced(), result)
        assertTrue(insertedOf<SleepSessionRecord>().isEmpty())
        assertTrue(asked.any { it.first == WearLinkProtocol.CAP_HRV })
        assertEquals(minutes.maxOf { it.time }, cursors.sleepCursor(WATCH.id))
    }

    @Test
    fun `with the switch on a background sync blind to other apps still writes the night`() = runTest {
        coEvery { healthConnect.readsOtherAppsDataNow() } returns false

        syncNight()

        assertEquals(1, insertedOf<SleepSessionRecord>().size)
    }

    @Test
    fun `a failed delete of our superseded night is logged and the sync goes on`() = runTest {
        sleepBesideOthers = false
        holdSleepSessions("sleep_as_android_1", "wearos_sleep_est_2026-10-08")
        coEvery { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, any()) } throws IllegalStateException("busy")

        val result = syncNight()

        assertEquals(synced(), result)
        assertTrue(asked.any { it.first == WearLinkProtocol.CAP_HRV })
    }

    @Test
    fun `an earlier estimate of the same nap with another onset is deleted`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        answerNaps(true)
        val earlier = mockk<SleepSessionRecord> {
            every { metadata } returns Metadata.manualEntry(clientRecordId = "wearos_nap_1")
        }
        coEvery { healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, any(), any(), any()) } coAnswers {
            arg<suspend (List<androidx.health.connect.client.records.Record>) -> Unit>(3).invoke(listOf(earlier))
        }

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        coVerify { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, listOf("wearos_nap_1")) }
        assertEquals(1, insertedOf<SleepSessionRecord>().size)
    }

    @Test
    fun `one watch's nap clean-up leaves another watch's naps alone`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(napDayMinutes(), hasMore = false)
        answerNaps(true)
        val othersNap = mockk<SleepSessionRecord> {
            every { metadata } returns Metadata.manualEntry(clientRecordId = "wearos_nap_1@ab12cd34")
        }
        coEvery { healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, any(), any(), any()) } coAnswers {
            arg<suspend (List<androidx.health.connect.client.records.Record>) -> Unit>(3).invoke(listOf(othersNap))
        }

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        coVerify(exactly = 0) {
            importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, match { "wearos_nap_1@ab12cd34" in it })
        }
    }

    @Test
    fun `a second watch of the family writes under its own salt, the first's ids unchanged`() = runTest {
        pages += WearOsHeartRatePage(samples(0, 10), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 40)

        service().sync(WATCH.copy(id = "watch-2", idSalt = "ab12cd34"), SyncTrigger.REQUESTED, null)

        val ids = insertCalls.flatten().mapNotNull { it.metadata.clientRecordId }
        assertTrue(ids.isNotEmpty())
        assertTrue(ids.toString(), ids.all { it.endsWith("@ab12cd34") })
        assertTrue(WearOsStepsImport.clientRecordId(t0) == "wearos_steps_${t0.toEpochMilli()}")
    }

    @Test
    fun `an estimated night also gives its nocturnal resting heart rate`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(nightMinutes(), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val resting = insertedOf<RestingHeartRateRecord>().single()
        assertEquals("wearos_rhr_est_2026-10-08", resting.metadata.clientRecordId)
        // The asleep minutes run 50.0 to 53.9 bpm in a 40-minute cycle; the lowest half hour averages about 51.
        assertTrue(resting.beatsPerMinute in 50L..52L)
    }

    /** The resting heart rates Health Connect holds for any day read, by `clientRecordId`. */
    private fun holdRestingHeartRates(vararg clientIds: String) {
        val held = clientIds.map { id ->
            mockk<RestingHeartRateRecord> { every { metadata } returns Metadata.manualEntry(clientRecordId = id) }
        }
        coEvery { healthConnect.forEachSyncRecordPage(RestingHeartRateRecord::class, any(), any(), any()) } coAnswers {
            arg<suspend (List<androidx.health.connect.client.records.Record>) -> Unit>(3).invoke(held)
        }
    }

    private suspend fun syncNight(minutes: List<WearSleepMinute> = nightMinutes()): DeviceSyncResult {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        sleepPages += WearOsSleepMinutePage(minutes, hasMore = false)
        return service().sync(WATCH, SyncTrigger.REQUESTED, null)
    }

    @Test
    fun `a resting heart rate from elsewhere wins over the estimate`() = runTest {
        holdRestingHeartRates("samsung_rhr_1")

        syncNight()

        assertTrue(insertedOf<RestingHeartRateRecord>().isEmpty())
        assertEquals(1, insertedOf<SleepSessionRecord>().size)
    }

    @Test
    fun `the resting heart rate looks at the calendar day of the night's end`() = runTest {
        syncNight()

        // The night ends 08:00 local on 2026-10-08, in +02:00.
        coVerify {
            healthConnect.forEachSyncRecordPage(
                RestingHeartRateRecord::class,
                Instant.parse("2026-10-07T22:00:00Z"),
                Instant.parse("2026-10-08T22:00:00Z"),
                any(),
            )
        }
    }

    @Test
    fun `a vendor value that arrives after ours removes ours`() = runTest {
        holdRestingHeartRates("samsung_rhr_1", "wearos_rhr_est_2026-10-08")

        syncNight()

        assertTrue(insertedOf<RestingHeartRateRecord>().isEmpty())
        coVerify { importRepository.deleteImportedRecordsByClientIds(RestingHeartRateRecord::class, listOf("wearos_rhr_est_2026-10-08")) }
    }

    @Test
    fun `a failed read of the resting heart rates writes none`() = runTest {
        coEvery { healthConnect.forEachSyncRecordPage(RestingHeartRateRecord::class, any(), any(), any()) } throws SecurityException("no read grant")

        val result = syncNight()

        assertTrue(insertedOf<RestingHeartRateRecord>().isEmpty())
        assertEquals(synced(nights = 1), result)
    }

    @Test
    fun `without the grants for resting heart rate none is written and the card is told`() = runTest {
        coEvery { healthConnect.grantedPermissions() } returns
            setOf(STEPS_WRITE, CALORIES_WRITE, EXERCISE_READ, WEIGHT_READ, RESTING_HR_WRITE, SLEEP_WRITE)

        val result = syncNight()

        assertTrue(insertedOf<RestingHeartRateRecord>().isEmpty())
        assertEquals(
            synced(nights = 1, skipped = setOf(SkippedSeries(HealthSeries.RESTING_HEART_RATE, SkipReason.PERMISSION, setOf(RESTING_HR_READ)))),
            result,
        )
    }

    @Test
    fun `in the background, when other apps' values are unreadable, no resting heart rate is written`() = runTest {
        coEvery { healthConnect.readsOtherAppsDataNow() } returns false

        syncNight()

        assertTrue(insertedOf<RestingHeartRateRecord>().isEmpty())
        assertEquals(1, insertedOf<SleepSessionRecord>().size)
    }

    @Test
    fun `a night that is still running gets no resting heart rate yet`() = runTest {
        // Ten minutes after waking: the estimator still expects more sleep.
        val running = nightMinutes().filter { it.time < Instant.parse("2026-10-08T04:10:00Z") }

        syncNight(running)

        assertTrue(insertedOf<RestingHeartRateRecord>().isEmpty())
    }

    @Test
    fun `a resting heart rate Health Connect holds at a higher version is replaced`() = runTest {
        healthConnectVersions["wearos_rhr_est_2026-10-08"] = Long.MAX_VALUE

        syncNight()

        coVerify { importRepository.deleteImportedRecordsByClientIds(RestingHeartRateRecord::class, listOf("wearos_rhr_est_2026-10-08")) }
        assertEquals(t0.toEpochMilli(), healthConnectVersions["wearos_rhr_est_2026-10-08"])
    }

    @Test
    fun `a failing weight lookup falls back to no walking energy instead of aborting the sync`() = runTest {
        val failingService = WearOsWatchSyncService(
            nodePort = nodePort,
            cursors = cursors,
            importRepository = importRepository,
            bleDeviceRepository = deviceRepository,
                healthConnect = healthConnect,
            linkStore = linkStore,
            weightKg = { throw RuntimeException("Health Connect transient error") },
            clock = { t0 },
            zone = { ZoneId.of("+02:00") },
        )
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 110)

        val result = failingService.sync(WATCH, SyncTrigger.REQUESTED, null)

        // Not "add your weight": one may well be there.
        assertEquals(synced(stepMinutes = 1), result)
        assertEquals(1, insertedOf<StepsRecord>().size)
        assertTrue(insertedOf<ActiveCaloriesBurnedRecord>().isEmpty())
    }

    @Test
    fun `walking energy skips minutes overlapping an exercise session in Health Connect`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += listOf(WearOsStepMinute(t0, 100), WearOsStepMinute(t0.plusSeconds(60), 100))
        coEvery { healthConnect.readExerciseSessionRanges(any(), any()) } returns listOf(t0..t0.plusSeconds(60))

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(listOf(t0.plusSeconds(60)), insertedOf<ActiveCaloriesBurnedRecord>().map { it.startTime })
    }

    @Test
    fun `a workout's energy replaces the walking energy of its minutes, and the day names it`() = runTest {
        coEvery { healthConnect.grantedPermissions() } returns
            setOf(STEPS_WRITE, CALORIES_WRITE, EXERCISE_READ, HealthPermission.getWritePermission(ExerciseSessionRecord::class))
        coEvery { healthConnect.readDayTotals(any(), any()) } returns mapOf(LocalDate.of(2026, 10, 7) to DayTotals(activeKcal = 300.0))
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        // The minutes at t0 and +60 are the workout's, the one at +900 is a walk after it.
        watchSteps += listOf(0L, 60L, 900L).map { WearOsStepMinute(t0.plusSeconds(it), 110) }
        watchWorkouts += WearOsWorkout(
            start = t0, end = t0.plusSeconds(600), exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            steps = null, distanceMetres = null, ascentMetres = null, pauses = emptyList(), route = emptyList(),
        )

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val kept = healthConnectVersions.keys.filter { "kcal" in it || "energy" in it }.toSet()
        assertEquals(
            setOf("wearos_walk_kcal_${t0.plusSeconds(900).toEpochMilli()}", "wearos_workout_energy_${t0.toEpochMilli()}"),
            kept,
        )
        assertEquals(listOf(t0.epochSecond), pushedDays.first { it.epochDay == LocalDate.of(2026, 10, 7).toEpochDay() }.includedWorkouts)
    }

    @Test
    fun `walking minutes all inside a recorded workout ask for no weight`() = runTest {
        weight = null
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 150)
        coEvery { healthConnect.readExerciseSessionRanges(any(), any()) } returns listOf(t0..t0.plusSeconds(60))

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(stepMinutes = 1), result)
    }

    @Test
    fun `the session read reaches back to a workout begun before the first minute`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        watchSteps += WearOsStepMinute(t0, 100)
        val from = slot<Instant>()
        coEvery { healthConnect.readExerciseSessionRanges(capture(from), any()) } returns emptyList()

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        // A two-hour run that began well before the minute is inside the window.
        assertTrue(from.captured.isBefore(t0.minusSeconds(2 * 3600)))
    }

    @Test
    fun `a watch that stops answering during the sleep pull keeps the heart rate and says so`() = runTest {
        pages += WearOsHeartRatePage(samples(0, 10), hasMore = false)
        sleepPullFailure = WearOsLinkFailure.NoAnswer()

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(result is DeviceSyncResult.Failed)
        assertEquals(SyncFailure.Interrupted, (result as DeviceSyncResult.Failed).failure)
        assertEquals(t0.plusSeconds(10), cursors.heartRateCursor(WATCH.id))
        assertEquals(Instant.EPOCH, cursors.sleepCursor(WATCH.id))
    }

    @Test
    fun `a pending confirmation or a refusal is a typed failure that the status row shows`() = runTest {
        pullFailure = WearOsLinkFailure.PendingConfirmation()

        val pending = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(SyncFailure.Described(R.string.settings_watch_wearos_status_pending), (pending as DeviceSyncResult.Failed).failure)
        assertEquals(WearOsAppStatus.PENDING_CONFIRMATION, linkStore.snapshots.value.getValue(WATCH.id).status)
        // A refusal is not retried: one pull, one failure.
        assertEquals(1, pullsSince.size)

        pullFailure = WearOsLinkFailure.Unauthorized(WearLinkProtocol.UnauthorizedReason.MISMATCH)
        val refused = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(SyncFailure.Described(R.string.settings_watch_wearos_status_unauthorized_mismatch), (refused as DeviceSyncResult.Failed).failure)
    }

    @Test
    fun `a success records the running status`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(WearOsAppStatus.APP_RUNNING, linkStore.snapshots.value.getValue(WATCH.id).status)
    }

    @Test
    fun `nothing new is still a success, and the watch is stamped`() = runTest {
        cursors.setHeartRateCursor(WATCH.id, t0)
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(), result)
        assertEquals(listOf(t0), pullsSince)
        assertEquals(t0, cursors.heartRateCursor(WATCH.id))
        coVerify(exactly = 0) { importRepository.insertImportedRecords(any()) }
        coVerify(exactly = 1) { deviceRepository.markSynced(WATCH.id, any()) }
    }

    @Test
    fun `the first pull hands the time cursor over, and the next starts at the watch's own cursor`() = runTest {
        cursors.setHeartRateCursor(WATCH.id, t0)
        pages += WearOsHeartRatePage(samples(10, 20), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)
        // A sample the watch wrote late, behind the newest already written: the watch's cursor brings it.
        pages += WearOsHeartRatePage(samples(5), hasMore = false)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val newest = t0.plusSeconds(20).toEpochMilli()
        assertEquals(listOf("t${t0.toEpochMilli()}", "f.$newest"), asked.filter { it.first == "hr" }.map { it.second })
        assertEquals(synced(samples = 1), result)
        assertEquals("f.${t0.plusSeconds(5).toEpochMilli()}", cursors.seriesCursor(WATCH.id, "hr"))
        // The time cursor keeps the newest time; it only hands over.
        assertEquals(t0.plusSeconds(20), cursors.heartRateCursor(WATCH.id))
    }

    @Test
    fun `no bonded watch fails the sync and stamps nothing`() = runTest {
        pages += null

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(result is DeviceSyncResult.Failed)
        assertEquals(SyncFailure.Described(R.string.settings_watch_wearos_bt_not_paired), (result as DeviceSyncResult.Failed).failure)
        assertEquals(WearOsAppStatus.NOT_PAIRED, linkStore.snapshots.value.getValue(WATCH.id).status)
        coVerify(exactly = 0) { deviceRepository.markSynced(any(), any()) }
    }

    @Test
    fun `a silent watch fails the sync without moving the cursor`() = runTest {
        pullFailure = WearOsLinkFailure.NoAnswer()

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(result is DeviceSyncResult.Failed)
        assertEquals(SyncFailure.Described(R.string.settings_watch_wearos_app_no_answer, transient = true), (result as DeviceSyncResult.Failed).failure)
        assertEquals(WearOsAppStatus.NO_ANSWER, linkStore.snapshots.value.getValue(WATCH.id).status)
        assertEquals(Instant.EPOCH, cursors.heartRateCursor(WATCH.id))
        coVerify(exactly = 0) { deviceRepository.markSynced(any(), any()) }
    }

    @Test
    fun `a link lost mid-way keeps what was written and says so`() = runTest {
        pages += WearOsHeartRatePage(samples(0, 10), hasMore = true)
        pullFailure = WearOsLinkFailure.NoAnswer()

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(result is DeviceSyncResult.Failed)
        assertEquals(SyncFailure.Interrupted, (result as DeviceSyncResult.Failed).failure)
        assertEquals(t0.plusSeconds(10), cursors.heartRateCursor(WATCH.id))
        coVerify(exactly = 1) { importRepository.insertImportedRecords(any()) }
        coVerify(exactly = 0) { deviceRepository.markSynced(any(), any()) }
    }

    @Test
    fun `a refused Health Connect write names the permission and leaves the cursor`() = runTest {
        pages += WearOsHeartRatePage(samples(0, 10), hasMore = false)
        coEvery { importRepository.insertImportedRecords(any()) } throws SecurityException("WRITE_HEART_RATE")

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(result is DeviceSyncResult.Failed)
        assertEquals(SyncFailure.HealthConnectPermission, (result as DeviceSyncResult.Failed).failure)
        assertEquals(Instant.EPOCH, cursors.heartRateCursor(WATCH.id))
    }

    private fun hrvWindow(minutesAfterT0: Long, rmssd: Double = 45.0) =
        WearOsHrvWindow(t0.plusSeconds(minutesAfterT0 * 60), rmssd, beats = 280)

    @Test
    fun `night HRV windows are written as RMSSD records with a deterministic id, and the cursor moves`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        coEvery { healthConnect.grantedPermissions() } returns setOf(HRV_WRITE)
        hrvPages += WearOsHrvPage(listOf(hrvWindow(0), hrvWindow(30, 61.5)), hasMore = false)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val records = insertedOf<HeartRateVariabilityRmssdRecord>()
        assertEquals(listOf(45.0, 61.5), records.map { it.heartRateVariabilityMillis })
        assertEquals("wearos_hrv_${t0.toEpochMilli()}", records[0].metadata.clientRecordId)
        assertEquals(t0.plusSeconds(1800), cursors.hrvCursor(WATCH.id))
        assertTrue((result as DeviceSyncResult.Succeeded).skipped.none { it.series == HealthSeries.HEART_RATE_VARIABILITY })
    }

    @Test
    fun `a window pulled twice is written once`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        coEvery { healthConnect.grantedPermissions() } returns setOf(HRV_WRITE)
        hrvPages += WearOsHrvPage(listOf(hrvWindow(0)), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)
        cursors.setHrvCursor(WATCH.id, Instant.EPOCH)
        hrvPages += WearOsHrvPage(listOf(hrvWindow(0)), hasMore = false)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(1, insertedOf<HeartRateVariabilityRmssdRecord>().size)
    }

    @Test
    fun `the first HRV pull hands its time cursor over, and the next starts at the watch's cursor`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        coEvery { healthConnect.grantedPermissions() } returns setOf(HRV_WRITE)
        cursors.setHrvCursor(WATCH.id, t0)
        hrvPages += WearOsHrvPage(listOf(hrvWindow(30)), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val window = t0.plusSeconds(30 * 60).toEpochMilli()
        assertEquals(listOf("t${t0.toEpochMilli()}", "f.$window"), asked.filter { it.first == "hv" }.map { it.second })
        assertEquals(listOf(t0, Instant.ofEpochMilli(window)), hrvPullsSince)
    }

    @Test
    fun `without the write grant the windows stay on the watch, the card is told and the sync goes on`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        hrvPages += WearOsHrvPage(listOf(hrvWindow(0)), hasMore = false)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<HeartRateVariabilityRmssdRecord>().isEmpty())
        assertEquals(Instant.EPOCH, cursors.hrvCursor(WATCH.id))
        assertEquals(
            synced(skipped = setOf(SkippedSeries(HealthSeries.HEART_RATE_VARIABILITY, SkipReason.PERMISSION, setOf(HRV_WRITE)))),
            result,
        )
    }

    @Test
    fun `a write refused after the grant check is the same as a missing grant`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        coEvery { healthConnect.grantedPermissions() } returns setOf(HRV_WRITE)
        refused = { it is HeartRateVariabilityRmssdRecord }
        hrvPages += WearOsHrvPage(listOf(hrvWindow(0)), hasMore = false)

        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(Instant.EPOCH, cursors.hrvCursor(WATCH.id))
        assertTrue(result is DeviceSyncResult.Succeeded)
    }

    @Test
    fun `no HRV on the watch is no entry on the card`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        val result = service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(synced(), result)
        assertEquals(Instant.EPOCH, cursors.hrvCursor(WATCH.id))
    }

    @Test
    fun `a value Health Connect would refuse is dropped and the cursor still moves`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        coEvery { healthConnect.grantedPermissions() } returns setOf(HRV_WRITE)
        hrvPages += WearOsHrvPage(listOf(hrvWindow(0, rmssd = 250.0)), hasMore = false)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertTrue(insertedOf<HeartRateVariabilityRmssdRecord>().isEmpty())
        assertEquals(t0, cursors.hrvCursor(WATCH.id))
    }

    @Test
    fun `with the breathing switch off the watch is not even asked`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        respiratoryPages += WearOsRespiratoryPage(listOf(WearOsRespiratoryWindow(t0, 14.2, 2)), hasMore = false)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        assertEquals(0, respiratoryPulls)
        assertTrue(insertedOf<RespiratoryRateRecord>().isEmpty())
    }

    @Test
    fun `with the switch on each window is one breathing rate record and the cursor moves`() = runTest {
        writeBreathing = true
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        coEvery { healthConnect.grantedPermissions() } returns setOf(RESPIRATORY_WRITE)
        respiratoryPages += WearOsRespiratoryPage(listOf(WearOsRespiratoryWindow(t0, 14.2, 2)), hasMore = false)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val record = insertedOf<RespiratoryRateRecord>().single()
        assertEquals(14.2, record.rate, 1e-9)
        assertEquals("wearos_rr_${t0.toEpochMilli()}", record.metadata.clientRecordId)
        assertEquals(t0, cursors.respiratoryCursor(WATCH.id))
    }

    @Test
    fun `an SpO2 measurement is one oxygen saturation record with a deterministic id`() = runTest {
        pages += WearOsHeartRatePage(emptyList(), hasMore = false)
        coEvery { healthConnect.grantedPermissions() } returns setOf(SPO2_WRITE)
        spo2Pages += WearOsSpo2Page(listOf(WearOsSpo2Measurement(t0, 95)), hasMore = false)

        service().sync(WATCH, SyncTrigger.REQUESTED, null)

        val record = insertedOf<OxygenSaturationRecord>().single()
        assertEquals(95.0, record.percentage.value, 1e-9)
        assertEquals("wearos_spo2_${t0.toEpochMilli()}", record.metadata.clientRecordId)
        assertEquals(t0, cursors.spo2Cursor(WATCH.id))
    }

    private companion object {
        val SPO2_WRITE = HealthPermission.getWritePermission(OxygenSaturationRecord::class)
        val RESPIRATORY_WRITE = HealthPermission.getWritePermission(RespiratoryRateRecord::class)
        val HRV_WRITE = HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)
        const val STEP_PAGE = 2

        val RESTING_HR_READ = HealthPermission.getReadPermission(RestingHeartRateRecord::class)
        val RESTING_HR_WRITE = HealthPermission.getWritePermission(RestingHeartRateRecord::class)
        val STEPS_WRITE = HealthPermission.getWritePermission(StepsRecord::class)
        val SLEEP_WRITE = HealthPermission.getWritePermission(SleepSessionRecord::class)
        val CALORIES_WRITE = HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class)
        val EXERCISE_READ = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        val WEIGHT_READ = HealthPermission.getReadPermission(androidx.health.connect.client.records.WeightRecord::class)

        val WATCH = BleSensorDevice(
            id = "watch-1",
            displayName = "Galaxy Watch8",
            address = "AA:BB:CC:DD:EE:FF",
            bluetoothName = "Galaxy Watch8 (89FZ)",
            capabilities = emptySet(),
            enabled = true,
            wheelCircumferenceMm = null,
            addedAt = Instant.parse("2026-01-01T00:00:00Z"),
            kind = BleDeviceKind.WATCH,
            integration = DeviceIntegration.WEAROS,
        )
    }
}

/** A success as the Wear OS sync reports it: every count, zeros included, and what it left out. */
private fun synced(
    samples: Int = 0,
    stepMinutes: Int = 0,
    nights: Int = 0,
    skipped: Set<SkippedSeries> = emptySet(),
    moreRemains: Boolean = false,
) = DeviceSyncResult.Succeeded(
    written = mapOf(
        SyncTally.HEART_RATE_SAMPLES to samples,
        SyncTally.STEP_MINUTES to stepMinutes,
        SyncTally.SLEEP_NIGHTS to nights,
    ),
    skipped = skipped,
    moreRemains = moreRemains,
)

/**
 * The watch's step minutes as its store keeps them: one per minute, numbered again on every
 * write, and paged by those numbers as `SINCE` pages them (cursor `s.<number>`).
 */
private class WatchStepMinutes {
    private val rows = ArrayList<Pair<Long, WearOsStepMinute>>()
    private var seq = 0L

    operator fun plusAssign(minute: WearOsStepMinute) {
        rows.removeAll { it.second.start == minute.start }
        rows += ++seq to minute
    }

    operator fun plusAssign(minutes: List<WearOsStepMinute>) = minutes.forEach { plusAssign(it) }

    /** Rewrites the minute [minute] names, as late steps do on the watch. */
    operator fun set(@Suppress("UNUSED_PARAMETER") index: Int, minute: WearOsStepMinute) = plusAssign(minute)

    fun page(cursor: String, limit: Int): WearOsSeriesPage<WearOsStepMinute> {
        val ordered = rows.sortedBy { it.first }
        val after = if (cursor.startsWith("t")) {
            val time = Instant.ofEpochMilli(cursor.drop(1).toLong())
            ordered.firstOrNull { it.second.start.isAfter(time) }?.let { it.first - 1 } ?: ordered.lastOrNull()?.first ?: 0L
        } else {
            cursor.removePrefix("s.").toLong()
        }
        val newer = ordered.filter { it.first > after }
        val taken = newer.take(limit)
        return WearOsSeriesPage(taken.map { it.second }, "s.${taken.lastOrNull()?.first ?: after}", newer.size > limit)
    }
}

// One page as the fake watch hands it out, by series: the values and whether more follow.
private data class WearOsHeartRatePage(val samples: List<WearOsHeartRateSample>, val hasMore: Boolean)
private data class WearOsSleepMinutePage(val minutes: List<WearSleepMinute>, val hasMore: Boolean)
private data class WearOsAscentPage(val minutes: List<WearOsAscentMinute>, val hasMore: Boolean)
private data class WearOsHrvPage(val windows: List<WearOsHrvWindow>, val hasMore: Boolean)
private data class WearOsRespiratoryPage(val windows: List<WearOsRespiratoryWindow>, val hasMore: Boolean)
private data class WearOsSpo2Page(val measurements: List<WearOsSpo2Measurement>, val hasMore: Boolean)
