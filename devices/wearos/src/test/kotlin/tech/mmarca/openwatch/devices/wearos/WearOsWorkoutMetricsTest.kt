package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import tech.mmarca.healthcalculations.insights.RunAnalysis
import tech.mmarca.healthcalculations.insights.RunSplitAnalysis
import org.junit.Test
import tech.mmarca.healthcalculations.insights.HeartRateRecoveryQuality
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.data.repository.HealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.saltedRecordId
import tech.mmarca.openwatch.healthconnect.HealthConnectReads
import tech.mmarca.openwatch.wearlink.WorkoutMetrics

class WearOsWorkoutMetricsTest {

    private val start = Instant.parse("2026-11-09T19:35:00Z")
    private val workout = WearOsWorkout(
        start = start,
        end = start.plusSeconds(3600),
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        steps = null,
        distanceMetres = null,
        ascentMetres = null,
        pauses = emptyList(),
        route = emptyList(),
    )

    @Test
    fun `a run's notes carry cadence, stride, power, the best kilometre and the halves`() {
        val run = RunAnalysis(
            splits = listOf(
                RunSplitAnalysis(1, 312.0, 150.0, 168.0, 1.1, 0.0, 312.0, 200.0),
                RunSplitAnalysis(2, 298.0, 152.0, 170.0, 1.12, 0.0, 298.0, 210.0),
            ),
            bestSplitIndex = 2,
            secondHalfPaceDeltaSecondsPerKilometer = -14.0,
            paceVariationPercent = 3.0,
            aerobicDecouplingPercent = 2.46,
            averageCadenceStepsPerMinute = 169.0,
            averageStrideLengthMeters = 1.11,
            averagePowerWatts = 205.0,
        )

        val notes = WearOsWorkoutMetrics.notes(summary().copy(run = run))!!

        assertTrue(notes, "Cadence 169 spm. Stride 1.11 m. Power 205 W (estimated from pace, grade and weight). Best km 2 at 4:58/km. Second half faster by 14 s/km. Decoupling 2.5%" in notes)
    }

    @Test
    fun `halves within half a second a kilometre read as the same pace`() {
        val run = RunAnalysis(
            splits = emptyList(), bestSplitIndex = null, secondHalfPaceDeltaSecondsPerKilometer = 0.3, paceVariationPercent = null,
            aerobicDecouplingPercent = null, averageCadenceStepsPerMinute = null, averageStrideLengthMeters = null, averagePowerWatts = null,
        )

        assertTrue(WearOsWorkoutMetrics.notes(summary().copy(run = run))!!.contains("Second half at the same pace"))
    }

    private fun summary(vo2: Double? = null, splits: List<WorkoutMetrics.Split> = emptyList()) = WorkoutMetrics.Summary(
        averageBpm = 120, maxBpm = 160, zoneSeconds = listOf(600L, 1200L, 1800L, 0L, 0L), trimp = 85.4,
        activeKcal = null, totalKcal = null, splits = splits, paceSecondsPerKm = null, vo2Max = vo2,
    )

    @Test
    fun `a goal reads as a sentence, a zone without a verdict, odd figures in seconds and metres`() {
        assertEquals("Goal 30 min, reached", WearOsWorkoutMetrics.goalNote("time:1800!"))
        assertEquals("Goal 5 km in 25 min, not reached", WearOsWorkoutMetrics.goalNote("pace:5000:1500"))
        assertEquals("Goal stay in zone 2", WearOsWorkoutMetrics.goalNote("zone:2"))
        assertEquals("Goal 90 s, reached", WearOsWorkoutMetrics.goalNote("time:90!"))
        assertEquals("Goal 500 m, not reached", WearOsWorkoutMetrics.goalNote("distance:500"))
        assertEquals("Goal 8 x 60 s hard, 60 s easy, reached", WearOsWorkoutMetrics.goalNote("interval:60:60:8!"))
        assertEquals("Goal plan of 3 steps, reached", WearOsWorkoutMetrics.goalNote("plan:d2000:d3000p240-299:t120!"))
        assertNull(WearOsWorkoutMetrics.goalNote(null))
        assertNull(WearOsWorkoutMetrics.goalNote("swim:3"))
    }

    @Test
    fun `cross-country skiing is named in the notes, downhill and other sessions are not`() {
        fun ski(sportId: String?, type: Int = ExerciseSessionRecord.EXERCISE_TYPE_SKIING) = workout.copy(exerciseType = type, sportId = sportId)
        assertEquals("Cross-country skiing, classic", WearOsWorkoutMetrics.sportNote(ski("xc_classic")))
        assertEquals("Cross-country skiing, skating", WearOsWorkoutMetrics.sportNote(ski("xc_skating")))
        assertNull(WearOsWorkoutMetrics.sportNote(ski(null)))
        assertNull(WearOsWorkoutMetrics.sportNote(ski("xc_classic", ExerciseSessionRecord.EXERCISE_TYPE_RUNNING)))
    }

    @Test
    fun `the notes name the figures`() {
        assertEquals("Heart rate avg 120, max 160 bpm. Zones (min) 10/20/30/0/0. TRIMP 85", WearOsWorkoutMetrics.notes(summary()))
        assertEquals(
            "Heart rate avg 120, max 160 bpm. Zones (min) 10/20/30/0/0. TRIMP 85. Recovery 1 min 25, 2 min 41 bpm",
            WearOsWorkoutMetrics.notes(summary().copy(recovery = WorkoutMetrics.Recovery(25, 41))),
        )
        val none = WorkoutMetrics.Summary(null, null, List(5) { 0L }, null, null, null, emptyList(), null, null)
        assertNull(WearOsWorkoutMetrics.notes(none))
    }

    @Test
    fun `the notes end with the sweat loss, which comes without figures too`() {
        assertEquals(
            "Heart rate avg 120, max 160 bpm. Zones (min) 10/20/30/0/0. TRIMP 85. Sweat loss 850 ml",
            WearOsWorkoutMetrics.notes(summary(), sweatLossMl = 850),
        )
        assertEquals("Sweat loss 850 ml", WearOsWorkoutMetrics.notes(null, sweatLossMl = 850))
        assertNull(WearOsWorkoutMetrics.notes(null, sweatLossMl = null))
        assertNull(WearOsWorkoutMetrics.notes(null, sweatLossMl = 0))
    }

    @Test
    fun `the link's shape carries the sweat loss`() {
        assertEquals(850, WearOsWorkoutMetrics.linkWorkout(workout.copy(sweatLossMl = 850)).sweatLossMl)
        assertNull(WearOsWorkoutMetrics.linkWorkout(workout).sweatLossMl)
    }

    @Test
    fun `the notes say when a recovery is not comparable or only approximate, as the watch's summary does`() {
        fun note(quality: HeartRateRecoveryQuality) =
            WearOsWorkoutMetrics.notes(summary().copy(recovery = WorkoutMetrics.Recovery(25, null, 150, quality)))!!.substringAfter("TRIMP 85. ")

        assertEquals("Recovery 1 min 25 bpm (effort not near-maximal)", note(HeartRateRecoveryQuality.NOT_COMPARABLE))
        assertEquals("Recovery 1 min 25 bpm (approximate)", note(HeartRateRecoveryQuality.APPROXIMATE))
        assertEquals("Recovery 1 min 25 bpm", note(HeartRateRecoveryQuality.CLEAN))
    }

    @Test
    fun `the splits are laps of a kilometre inside the session`() {
        val inside = WorkoutMetrics.Split(0, start.toEpochMilli(), start.plusSeconds(300).toEpochMilli(), 300)
        val past = WorkoutMetrics.Split(1, start.plusSeconds(3500).toEpochMilli(), start.plusSeconds(3700).toEpochMilli(), 200)

        val lap = WearOsWorkoutMetrics.laps(workout, summary(splits = listOf(inside, past))).single()

        assertEquals(start, lap.startTime)
        assertEquals(1000.0, lap.length!!.inMeters, 0.0)
    }

    @Test
    fun `a downhill ski or snowboard day has no kilometre laps, a cross-country one keeps them`() {
        val split = WorkoutMetrics.Split(0, start.toEpochMilli(), start.plusSeconds(300).toEpochMilli(), 300)
        val splits = summary(splits = listOf(split))

        assertTrue(WearOsWorkoutMetrics.laps(workout.copy(exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_SKIING), splits).isEmpty())
        assertTrue(WearOsWorkoutMetrics.laps(workout.copy(exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING), splits).isEmpty())
        assertEquals(
            1,
            WearOsWorkoutMetrics.laps(workout.copy(exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_SKIING, sportId = "cc"), splits).size,
        )
    }

    @Test
    fun `a VO2max needs its grant and Health Connect's range, and its id carries the watch's salt`() {
        val all = setOf(WearOsWorkoutMetrics.vo2Permission)

        val record = WearOsWorkoutMetrics.vo2Record(workout, summary(vo2 = 48.2), ZoneOffset.UTC, all, salt = "b")!!

        assertEquals(48.2, record.vo2MillilitersPerMinuteKilogram, 0.0)
        assertEquals(workout.end, record.time)
        assertEquals(saltedRecordId("wearos_workout_vo2_${start.toEpochMilli()}", "b"), record.metadata.clientRecordId)
        assertNull(WearOsWorkoutMetrics.vo2Record(workout, summary(vo2 = 48.2), ZoneOffset.UTC, emptySet()))
        assertNull(WearOsWorkoutMetrics.vo2Record(workout, summary(vo2 = 140.0), ZoneOffset.UTC, all))
        assertNull(WearOsWorkoutMetrics.vo2Record(workout, summary(), ZoneOffset.UTC, all))
    }

    @Test
    fun `the figures rest on this watch's own heart rate, not another app's or another watch's`() = runTest {
        val before = heartRate(start.minusSeconds(600), "wearos_hr_1", 600, bpm = 180)
        val own = heartRate(start, "wearos_hr_2", 300, bpm = 140)
        val otherWatch = heartRate(start.plusSeconds(60), saltedRecordId("wearos_hr_3", "other"), 200, bpm = 190)
        val otherApp = heartRate(start.plusSeconds(60), "samsung_1", 200, bpm = 190)
        val reads = mockk<HealthConnectReads> {
            coEvery { readMaxHeartRate(any(), any()) } returns null
            coEvery { forEachSyncRecordPage(HeartRateRecord::class, any(), any(), any()) } coAnswers {
                arg<suspend (List<Record>) -> Unit>(3).invoke(listOf(before, own, otherWatch, otherApp))
            }
            coEvery { forEachSyncRecordPage(neq(HeartRateRecord::class), any(), any(), any()) } returns Unit
        }
        val figures = WearOsWorkoutFigures(reads, profile = { BodyProfile(birthYear = 1990) }, zone = { ZoneOffset.UTC })

        val summary = figures.summarize(workout.copy(end = start.plusSeconds(300)), salt = "")!!

        assertEquals("neither the readings before the session nor another source's count", 140, summary.maxBpm)
        assertTrue("the zones rest on the age's maximum", summary.zoneSeconds.sum() > 0)
    }

    @Test
    fun `a run has its cadence and stride from the watch's own steps, which the app may write and not read`() = runTest {
        val end = start.plusSeconds(1_200)
        // Three kilometres due north at 2.5 m/s, a degree of latitude being about 111.2 km.
        val route = (0..120L).map { WearOsWorkoutPoint(start.plusSeconds(10 * it), 40.0 + it * 25 / 111_195.0, -3.7, 600.0, 5.0) }
        fun steps(id: String, count: Long) = (0 until 20L).map { minute ->
            val from = start.plusSeconds(60 * minute)
            StepsRecord(from, null, from.plusSeconds(60), null, count, Metadata.autoRecorded(device = Device(type = Device.TYPE_WATCH), clientRecordId = "$id$minute"))
        }
        val reads = mockk<HealthConnectReads> {
            coEvery { readMaxHeartRate(any(), any()) } returns null
            coEvery { forEachSyncRecordPage(HeartRateRecord::class, any(), any(), any()) } coAnswers {
                arg<suspend (List<Record>) -> Unit>(3).invoke(listOf(heartRate(start, "wearos_hr_1", 1_200, bpm = 140)))
            }
            coEvery { forEachSyncRecordPage(neq(HeartRateRecord::class), any(), any(), any()) } returns Unit
            // As Health Connect answers an app without READ_STEPS. After the catch-all: MockK takes the last matching answer.
            coEvery { forEachSyncRecordPage(StepsRecord::class, any(), any(), any()) } throws SecurityException("no READ_STEPS")
            coEvery { forEachOwnRecordPage(StepsRecord::class, any(), any(), any()) } coAnswers {
                arg<suspend (List<Record>) -> Unit>(3).invoke(steps("wearos_steps_", 160) + steps("fitbit_", 90))
            }
        }
        val figures = WearOsWorkoutFigures(reads, profile = { BodyProfile(birthYear = 1990) }, zone = { ZoneOffset.UTC })

        val run = figures.summarize(workout.copy(end = end, route = route), salt = "")?.run

        assertEquals(160.0, run!!.averageCadenceStepsPerMinute!!, 1.0)
        assertEquals(3_000.0 / (160 * 20), run.averageStrideLengthMeters!!, 0.02)
    }

    @Test
    fun `a failed steps read costs the run's cadence, not the figures`() = runTest {
        val reads = mockk<HealthConnectReads> {
            coEvery { readMaxHeartRate(any(), any()) } returns null
            coEvery { forEachSyncRecordPage(HeartRateRecord::class, any(), any(), any()) } coAnswers {
                arg<suspend (List<Record>) -> Unit>(3).invoke(listOf(heartRate(start, "wearos_hr_1", 300, bpm = 140)))
            }
            coEvery { forEachSyncRecordPage(neq(HeartRateRecord::class), any(), any(), any()) } returns Unit
            coEvery { forEachOwnRecordPage(StepsRecord::class, any(), any(), any()) } throws SecurityException("no grant")
        }
        val figures = WearOsWorkoutFigures(reads, profile = { BodyProfile(birthYear = 1990) }, zone = { ZoneOffset.UTC })

        val summary = figures.summarize(workout.copy(end = start.plusSeconds(300)), salt = "")

        assertEquals(140, summary?.maxBpm)
    }

    @Test
    fun `a recovery is read only where the two minutes after the stop hold a reading a second`() = runTest {
        val end = start.plusSeconds(300)
        val session = heartRate(start, "wearos_hr_1", 300, bpm = 160)
        // Two minutes after the stop: a second each, falling from 160 to 130 at one minute and 110 at two.
        val after = HeartRateRecord(
            startTime = end.plusSeconds(1),
            startZoneOffset = null,
            endTime = end.plusSeconds(125),
            endZoneOffset = null,
            samples = (1..125L).map { second -> HeartRateRecord.Sample(end.plusSeconds(second), if (second < 90) 130L else 110L) },
            metadata = Metadata.autoRecorded(device = Device(type = Device.TYPE_WATCH), clientRecordId = "wearos_hr_2"),
        )
        fun figures(records: List<Record>) = WearOsWorkoutFigures(
            mockk {
                coEvery { readMaxHeartRate(any(), any()) } returns null
                coEvery { forEachSyncRecordPage(HeartRateRecord::class, any(), any(), any()) } coAnswers {
                    arg<suspend (List<Record>) -> Unit>(3).invoke(records)
                }
                coEvery { forEachSyncRecordPage(neq(HeartRateRecord::class), any(), any(), any()) } returns Unit
            },
            profile = { BodyProfile(birthYear = 1990) },
            zone = { ZoneOffset.UTC },
        )

        val measured = figures(listOf(session, after)).summarize(workout.copy(end = end), salt = "")!!
        val none = figures(listOf(session)).summarize(workout.copy(end = end), salt = "")!!

        // Born 1990: about 183 bpm at most by Tanaka's formula, so a peak of 160 is short of near-maximal.
        val expected = WorkoutMetrics.Recovery(30, 50, peakBpm = 160, quality = HeartRateRecoveryQuality.NOT_COMPARABLE)
        assertEquals(expected, measured.recovery)
        assertNull(none.recovery)
    }

    @Test
    fun `the sync writes the figures with the session, and the session without them when they fail`() = runTest {
        val repository = mockk<HealthRecordStore>()
        val written = slot<List<Record>>()
        coEvery { repository.insertImportedRecords(capture(written)) } returns Unit
        val cursors = WearOsSyncCursorStore(FakeDeviceStateRepository())
        val split = WorkoutMetrics.Split(0, start.toEpochMilli(), start.plusSeconds(300).toEpochMilli(), 300)
        var figures: () -> WorkoutMetrics.Summary? = { summary(vo2 = 50.0, splits = listOf(split)) }
        val granted = WearOsWorkoutImport.permissions(workout) + WearOsWorkoutMetrics.vo2Permission
        val sync = WearOsWorkoutSync(repository, cursors, { granted }, { ZoneOffset.UTC }, summarize = { _, _ -> figures() })
        val page = WearOsWorkoutPage(listOf(workout), hasMore = false)

        sync.sync("watch") { since -> page.takeIf { since == Instant.EPOCH } ?: WearOsWorkoutPage(emptyList(), false) }

        val session = written.captured.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(1, session.laps.size)
        assertEquals("Heart rate avg 120, max 160 bpm. Zones (min) 10/20/30/0/0. TRIMP 85", session.notes)
        assertEquals(50.0, written.captured.filterIsInstance<Vo2MaxRecord>().single().vo2MillilitersPerMinuteKilogram, 0.0)

        figures = { throw IllegalStateException("no heart rate read") }
        cursors.setWorkoutCursor("watch", Instant.EPOCH)
        sync.sync("watch") { since -> page.takeIf { since == Instant.EPOCH } ?: WearOsWorkoutPage(emptyList(), false) }

        val plain = written.captured.single() as ExerciseSessionRecord
        assertTrue(plain.laps.isEmpty())
        assertNull(plain.notes)
    }

    @Test
    fun `a sweat loss reaches the notes with the figures and without them`() = runTest {
        val repository = mockk<HealthRecordStore>()
        val written = slot<List<Record>>()
        coEvery { repository.insertImportedRecords(capture(written)) } returns Unit
        val cursors = WearOsSyncCursorStore(FakeDeviceStateRepository())
        var figures: () -> WorkoutMetrics.Summary? = { summary() }
        val sync = WearOsWorkoutSync(repository, cursors, { WearOsWorkoutImport.permissions(workout) }, { ZoneOffset.UTC }, summarize = { _, _ -> figures() })
        val page = WearOsWorkoutPage(listOf(workout.copy(sweatLossMl = 640)), hasMore = false)
        val pull: suspend (Instant) -> WearOsWorkoutPage = { since -> page.takeIf { since == Instant.EPOCH } ?: WearOsWorkoutPage(emptyList(), false) }

        sync.sync("watch", pullPage = pull)
        assertEquals(
            "Heart rate avg 120, max 160 bpm. Zones (min) 10/20/30/0/0. TRIMP 85. Sweat loss 640 ml",
            written.captured.filterIsInstance<ExerciseSessionRecord>().single().notes,
        )

        figures = { throw IllegalStateException("no heart rate read") }
        cursors.setWorkoutCursor("watch", Instant.EPOCH)
        sync.sync("watch", pullPage = pull)
        assertEquals("Sweat loss 640 ml", (written.captured.single() as ExerciseSessionRecord).notes)
    }

    /** A heart rate record of [seconds] readings one a second from [from], under [id]. */
    private fun heartRate(from: Instant, id: String, seconds: Long, bpm: Long) = HeartRateRecord(
        startTime = from,
        startZoneOffset = null,
        endTime = from.plusSeconds(seconds),
        endZoneOffset = null,
        samples = (0 until seconds).map { HeartRateRecord.Sample(from.plusSeconds(it), bpm) },
        metadata = Metadata.autoRecorded(device = Device(type = Device.TYPE_WATCH), clientRecordId = id),
    )

    private fun swim() = WearOsWorkout(
        start = start,
        end = start.plusSeconds(600),
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        steps = null,
        distanceMetres = 100,
        ascentMetres = null,
        pauses = emptyList(),
        route = emptyList(),
        segments = listOf(
            WearOsSegment(start.plusSeconds(10), start.plusSeconds(40), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE, 16),
            WearOsSegment(start.plusSeconds(45), start.plusSeconds(75), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE, 18),
            WearOsSegment(start.plusSeconds(90), start.plusSeconds(120), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE, 17),
            WearOsSegment(start.plusSeconds(200), start.plusSeconds(240), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BREASTSTROKE, 12),
        ),
    )

    @Test
    fun `a pool swim's laps are its lengths, each of the pool's length`() {
        val laps = WearOsWorkoutMetrics.laps(swim(), null)

        assertEquals(4, laps.size)
        assertEquals(start.plusSeconds(10), laps.first().startTime)
        assertEquals(25.0, laps.first().length!!.inMeters, 0.0)
    }

    @Test
    fun `a pool swim's note names its lengths, strokes, SWOLF and main stroke`() {
        assertEquals("4 lengths, 100 m, 63 strokes, SWOLF 48, mostly freestyle", WearOsWorkoutMetrics.swimNote(swim()))
        assertNull(WearOsWorkoutMetrics.swimNote(workout))
    }

    private fun rowing() = swim().copy(
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE,
        distanceMetres = null,
        segments = listOf(
            WearOsSegment(start, start.plusSeconds(60), ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE, 24),
            WearOsSegment(start.plusSeconds(60), start.plusSeconds(120), ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE, 26),
            WearOsSegment(start.plusSeconds(120), start.plusSeconds(180), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE, 20),
        ),
    )

    @Test
    fun `a rowing machine's note counts its strokes and their rate, and has no laps`() {
        assertEquals("50 strokes, 25 strokes/min", WearOsWorkoutMetrics.machineNote(rowing()))
        assertNull(WearOsWorkoutMetrics.machineNote(swim()))
        assertTrue(WearOsWorkoutMetrics.laps(rowing(), null).isEmpty())
    }

    @Test
    fun `a strength workout's note counts its sets and repetitions`() {
        val strength = swim().copy(
            exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            distanceMetres = null,
            segments = listOf(
                WearOsSegment(start, start.plusSeconds(40), ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING, 12),
                WearOsSegment(start.plusSeconds(90), start.plusSeconds(130), ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING, 10),
            ),
        )
        assertEquals("2 sets, 22 reps (12/10)", WearOsWorkoutMetrics.strengthNote(strength))
        assertNull(WearOsWorkoutMetrics.strengthNote(rowing()))
        assertTrue(WearOsWorkoutMetrics.laps(strength, null).isEmpty())
    }
}
