package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.CardioMachine
import tech.mmarca.healthcalculations.insights.StrengthAnalysis
import tech.mmarca.healthcalculations.insights.WorkoutEnergyMethod
import tech.mmarca.healthcalculations.insights.WorkoutEnergyResult
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.data.repository.HealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.wearlink.WorkoutMetrics

class WearOsWorkoutImportTest {

    private val start = Instant.parse("2026-11-08T16:00:00Z")
    private val zone = ZoneOffset.ofHours(1)

    private fun run(route: Boolean = true, distance: Int? = 4200) = WearOsWorkout(
        start = start,
        end = start.plusSeconds(1800),
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        steps = 4000,
        distanceMetres = distance,
        ascentMetres = 12.0,
        pauses = listOf(start.plusSeconds(600)..start.plusSeconds(660)),
        route = if (!route) emptyList() else listOf(
            WearOsWorkoutPoint(start.minusSeconds(5), 47.5, 11.2, null, null),
            WearOsWorkoutPoint(start.plusSeconds(10), 47.5, 11.2, 534.0, 8.0),
            WearOsWorkoutPoint(start.plusSeconds(20), 47.5001, 11.2001, 534.5, 6.0),
        ),
    )

    @Test
    fun `a run becomes a session with its route inside it, its pause, and a distance`() {
        val records = WearOsWorkoutImport.records(run(), zone)
        val session = records.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, session.exerciseType)
        assertEquals("wearos_workout_${start.toEpochMilli()}", session.metadata.clientRecordId)
        assertEquals(ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE, session.segments.single().segmentType)
        val distance = records.filterIsInstance<DistanceRecord>().single()
        assertEquals(4200.0, distance.distance.inMeters, 1e-9)
        assertEquals(
            setOf(WearOsWorkoutImport.sessionPermission, WearOsWorkoutImport.routePermission, WearOsWorkoutImport.distancePermission),
            WearOsWorkoutImport.permissions(run()),
        )
    }

    @Test
    fun `overlapping pauses become one segment, Health Connect refuses overlaps`() {
        val overlapping = run().copy(
            pauses = listOf(
                start.plusSeconds(900)..start.plusSeconds(960),
                start.plusSeconds(600)..start.plusSeconds(700),
                start.plusSeconds(650)..start.plusSeconds(720),
            ),
        )
        val segments = WearOsWorkoutImport.records(overlapping, zone).filterIsInstance<ExerciseSessionRecord>().single().segments
        assertEquals(
            listOf(start.plusSeconds(600) to start.plusSeconds(720), start.plusSeconds(900) to start.plusSeconds(960)),
            segments.map { it.startTime to it.endTime },
        )
    }

    @Test
    fun `a ski workout recorded without GPS has no distance or route and asks only for the session`() {
        val ski = run(route = false, distance = null).copy(exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_SKIING)
        val records = WearOsWorkoutImport.records(ski, zone)

        assertTrue(records.single() is ExerciseSessionRecord)
        assertEquals(setOf(WearOsWorkoutImport.sessionPermission), WearOsWorkoutImport.permissions(ski))
    }

    @Test
    fun `an indoor workout asks only for the session`() {
        val records = WearOsWorkoutImport.records(run(route = false, distance = null), zone)
        assertTrue(records.single() is ExerciseSessionRecord)
        assertTrue((records.single() as ExerciseSessionRecord).exerciseRouteResult !is androidx.health.connect.client.records.ExerciseRouteResult.Data)
        assertEquals(setOf(WearOsWorkoutImport.sessionPermission), WearOsWorkoutImport.permissions(run(route = false, distance = null)))
    }

    @Test
    fun `without the grants nothing is written and the cursor stays, with them the cursor moves`() = runTest {
        val repository = mockk<HealthRecordStore>(relaxed = true)
        val cursors = WearOsSyncCursorStore(FakeDeviceStateRepository())
        var granted = setOf(WearOsWorkoutImport.sessionPermission)
        val sync = WearOsWorkoutSync(repository, cursors, { granted }, { zone })
        val page = WearOsWorkoutPage(listOf(run()), hasMore = false)

        val refused = sync.sync("watch") { page }!!
        assertEquals(0, refused.written)
        assertEquals(setOf(WearOsWorkoutImport.routePermission, WearOsWorkoutImport.distancePermission), refused.withheld)
        assertEquals(Instant.EPOCH, cursors.workoutCursor("watch"))

        granted = WearOsWorkoutImport.permissions(run())
        coEvery { repository.insertImportedRecords(any()) } returns Unit
        val done = sync.sync("watch") { since -> if (since == Instant.EPOCH) page else WearOsWorkoutPage(emptyList(), false) }!!
        assertEquals(1, done.written)
        assertEquals(start, cursors.workoutCursor("watch"))
        coVerify(exactly = 1) { repository.insertImportedRecords(any()) }
    }

    @Test
    fun `a workout with a route but without the route grant is written without it and the cursor moves`() = runTest {
        val repository = mockk<HealthRecordStore>(relaxed = true)
        val written = slot<List<Record>>()
        coEvery { repository.insertImportedRecords(capture(written)) } returns Unit
        val cursors = WearOsSyncCursorStore(FakeDeviceStateRepository())
        val granted = WearOsWorkoutImport.permissions(run()) - WearOsWorkoutImport.routePermission
        val sync = WearOsWorkoutSync(repository, cursors, { granted }, { zone })
        val page = WearOsWorkoutPage(listOf(run()), hasMore = false)

        val outcome = sync.sync("watch") { since -> if (since == Instant.EPOCH) page else WearOsWorkoutPage(emptyList(), false) }!!

        assertEquals(1, outcome.written)
        assertEquals(setOf(WearOsWorkoutImport.routePermission), outcome.withheld)
        assertTrue(written.captured.filterIsInstance<ExerciseSessionRecord>().single().exerciseRouteResult is androidx.health.connect.client.records.ExerciseRouteResult.NoData)
        assertEquals(start, cursors.workoutCursor("watch"))
    }

    // 30 on that day: Mifflin-St Jeor 1648.75 kcal/day, 33.2 kcal of it in the 29 minutes moved.
    private val body = BodyProfile(birthYear = 1996, weightKg = 70.0, heightCm = 175.0, sex = BiologicalSex.MALE)
    private val today = LocalDate.of(2026, 11, 8)

    private fun beat(seconds: Long, bpm: Int) = WorkoutMetrics.Beat(start.plusSeconds(seconds).toEpochMilli(), bpm)

    @Test
    fun `a run's calories come from the watch's heart rate, without the pause`() {
        val beats = listOf(
            beat(60, 150),
            beat(630, 60), // in the pause: left out
            beat(1200, 150),
            beat(1900, 60), // after the end: left out
        )
        val (record, result) = WearOsWorkoutImport.activeCalories(run(), zone, body, beats, today)

        // Keytel, men: 59.5051 kJ/min at 150 bpm, 412.44 kcal in 29 minutes, less 33.20 at rest.
        assertEquals(WorkoutEnergyMethod.HEART_RATE, (result as WorkoutEnergyResult.Estimate).method)
        assertEquals(379.2357536, record!!.energy.inKilocalories, 1e-6)
        assertEquals("wearos_workout_energy_${start.toEpochMilli()}", record.metadata.clientRecordId)
        assertEquals(start, record.startTime)
    }

    @Test
    fun `the calories are the watch summary's energy, from the mean over time rather than over readings`() {
        // Ten minutes a reading every ten seconds, then one a second: the readings' plain mean would lean to the second part.
        val beats = (0L until 600L step 10).map { beat(it, 120) } + (600L until 1800L).map { beat(it, if (it < 660) 120 else 160) }

        val (record, _) = WearOsWorkoutImport.activeCalories(run(), zone, body, beats, today)

        val watch = WorkoutMetrics.summarize(WearOsWorkoutMetrics.linkWorkout(run()), beats, null, body, today)
        assertEquals(watch.activeKcal!!, record!!.energy.inKilocalories, 1e-9)
    }

    @Test
    fun `without heart rate a run at a running pace is counted from its distance`() {
        // 4200 m in 29 minutes is 145 m/min: ACSM, 0.2 * 4200 * 70 / 1000 * 4.9 = 288.12 kcal.
        val (record, result) = WearOsWorkoutImport.activeCalories(run(), zone, body, emptyList(), today)

        assertEquals(WorkoutEnergyMethod.DISTANCE_ON_FOOT, (result as WorkoutEnergyResult.Estimate).method)
        assertEquals(288.12, record!!.energy.inKilocalories, 1e-6)
    }

    @Test
    fun `without a weight there is no record, and the result says what is missing`() {
        val (record, result) = WearOsWorkoutImport.activeCalories(run(), zone, body.copy(weightKg = null), emptyList(), today)

        assertNull(record)
        assertTrue(result is WorkoutEnergyResult.MissingInputs)
    }

    private fun swim() = WearOsWorkout(
        start = start,
        end = start.plusSeconds(600),
        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        steps = null,
        distanceMetres = 100,
        ascentMetres = null,
        pauses = listOf(start.plusSeconds(100)..start.plusSeconds(160)),
        route = emptyList(),
        segments = listOf(
            WearOsSegment(start.plusSeconds(10), start.plusSeconds(40), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE, 16),
            WearOsSegment(start.plusSeconds(45), start.plusSeconds(75), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE, 18),
            WearOsSegment(start.plusSeconds(90), start.plusSeconds(120), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE, 17),
            WearOsSegment(start.plusSeconds(200), start.plusSeconds(240), ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BREASTSTROKE, 12),
        ),
    )

    @Test
    fun `a pool swim's lengths are segments of their stroke with their strokes, none across a pause`() {
        val session = WearOsWorkoutImport.records(swim(), zone).filterIsInstance<ExerciseSessionRecord>().single()

        assertEquals(
            listOf(
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE to 16,
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE to 18,
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE to 0,
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BREASTSTROKE to 12,
            ),
            session.segments.map { it.segmentType to it.repetitions },
        )
    }

    @Test
    fun `lengths of another sport are not a swim's`() {
        assertTrue(WearOsWorkoutImport.analysedSegments(swim().copy(exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING)).isEmpty())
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
    fun `a rowing machine's minutes are its own segments with their strokes, and no swim's stroke`() {
        val session = WearOsWorkoutImport.records(rowing().copy(pauses = emptyList()), zone).filterIsInstance<ExerciseSessionRecord>().single()

        assertEquals(
            listOf(ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE to 24, ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE to 26),
            session.segments.map { it.segmentType to it.repetitions },
        )
    }

    @Test
    fun `every machine's minutes are a segment Health Connect takes in its session`() {
        // The record refuses a segment its session type does not allow, and the whole workout with it.
        for (machine in CardioMachine.entries) {
            val workout = swim().copy(
                exerciseType = machine.exerciseType,
                distanceMetres = null,
                pauses = emptyList(),
                segments = listOf(
                    WearOsSegment(start, start.plusSeconds(60), machine.segmentType, 90),
                    WearOsSegment(start.plusSeconds(60), start.plusSeconds(120), machine.segmentType, 92),
                ),
            )
            val session = WearOsWorkoutImport.records(workout, zone).filterIsInstance<ExerciseSessionRecord>().single()

            assertEquals("$machine", listOf(machine.segmentType to 90, machine.segmentType to 92), session.segments.map { it.segmentType to it.repetitions })
        }
    }

    @Test
    fun `a strength workout's sets are weightlifting segments with their repetitions`() {
        // Strength training and weightlifting both: Health Connect takes the segment in either session.
        for (type in StrengthAnalysis.EXERCISE_TYPES) {
            val strength = swim().copy(
                exerciseType = type,
                distanceMetres = null,
                pauses = emptyList(),
                segments = listOf(
                    WearOsSegment(start, start.plusSeconds(40), ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING, 12),
                    WearOsSegment(start.plusSeconds(90), start.plusSeconds(130), ExerciseSegment.EXERCISE_SEGMENT_TYPE_ROWING_MACHINE, 20),
                ),
            )
            val session = WearOsWorkoutImport.records(strength, zone).filterIsInstance<ExerciseSessionRecord>().single()

            assertEquals("$type", listOf(ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING to 12), session.segments.map { it.segmentType to it.repetitions })
        }
    }
}
