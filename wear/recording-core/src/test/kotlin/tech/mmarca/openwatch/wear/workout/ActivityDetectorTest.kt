package tech.mmarca.openwatch.wear.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.signal.MovementRhythm
import tech.mmarca.openwatch.wear.MovementMinute
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WorkoutSport

class ActivityDetectorTest {

    /** A minute boundary. */
    private val t0 = 1_700_000_040_000L

    private fun rows(vararg stepsPerMinute: Int) = stepsPerMinute.mapIndexed { i, steps ->
        WearLinkProtocol.StepMinute(t0 + i * 60_000L, steps)
    }

    /** Half way into the minute after the last row, so every row is a complete minute. */
    private fun nowAfter(count: Int) = t0 + count * 60_000L + 30_000L

    @Test fun `twelve minutes at a brisk pace are a walk from the first of them`() {
        val found = ActivityDetector.detect(rows(*IntArray(12) { 105 }), nowAfter(12))!!

        assertEquals(WorkoutSport.WALKING, found.sport)
        assertEquals(t0, found.startMillis)
        assertEquals(12, found.minutes)
        assertEquals(12 * 105, found.steps)
    }

    @Test fun `a steady high cadence is a run`() {
        val found = ActivityDetector.detect(rows(*IntArray(11) { 165 }), nowAfter(11))!!

        assertEquals(WorkoutSport.RUNNING, found.sport)
    }

    @Test fun `nine minutes are too short for a walk`() {
        assertNull(ActivityDetector.detect(rows(*IntArray(9) { 110 }), nowAfter(9)))
    }

    @Test fun `a run is offered after eight minutes, not seven`() {
        assertEquals(WorkoutSport.RUNNING, ActivityDetector.detect(rows(*IntArray(8) { 165 }), nowAfter(8))!!.sport)
        assertNull(ActivityDetector.detect(rows(*IntArray(7) { 165 }), nowAfter(7)))
    }

    @Test fun `a stroll at eighty steps a minute is a walk, a slower pace is no workout`() {
        assertEquals(WorkoutSport.WALKING, ActivityDetector.detect(rows(*IntArray(12) { 80 }), nowAfter(12))!!.sport)
        assertNull(ActivityDetector.detect(rows(*IntArray(20) { 79 }), nowAfter(20)))
    }

    @Test fun `one slow minute at a crossing does not break the walk`() {
        val steps = IntArray(12) { 105 }.also { it[6] = 45 }

        val found = ActivityDetector.detect(rows(*steps), nowAfter(12))!!

        assertEquals(12, found.minutes)
        assertEquals(11 * 105 + 45, found.steps)
    }

    @Test fun `a pause of several minutes ends the run, and only the part since counts`() {
        val steps = IntArray(8) { 105 } + IntArray(3) { 5 } + IntArray(6) { 110 }

        assertNull(ActivityDetector.detect(rows(*steps), nowAfter(17)))
    }

    @Test fun `an activity that ended minutes ago is not offered`() {
        assertNull(ActivityDetector.detect(rows(*IntArray(12) { 105 }), nowAfter(12) + 5 * 60_000L))
    }

    @Test fun `the minute still being written is left out`() {
        // Eleven complete minutes and a twelfth, half written, with few steps so far.
        val found = ActivityDetector.detect(rows(*(IntArray(11) { 105 } + intArrayOf(12))), nowAfter(11))!!

        assertEquals(11, found.minutes)
        assertEquals(11 * 105, found.steps)
    }

    /** Six samples a minute, as the heart rate is kept at full rate. */
    private fun heartRate(vararg bpmPerMinute: Int) = bpmPerMinute.flatMapIndexed { i, bpm ->
        (0 until 6).map { WearLinkProtocol.HeartRateSample(t0 + i * 60_000L + it * 10_000L, bpm) }
    }

    /** Zone 2's lower bound for a maximum of 190 and a resting rate of 60: 60 + 0.3 x 130. */
    private val light = 99

    @Test fun `twelve minutes of a raised heart rate with few steps are a ride`() {
        val found = ActivityDetector.detectRide(rows(*IntArray(12) { 4 }), heartRate(*IntArray(12) { 130 }), nowAfter(12), light)!!

        assertEquals(WorkoutSport.BIKING, found.sport)
        assertEquals(t0, found.startMillis)
        assertEquals(12, found.minutes)
        assertEquals(130, found.heartRateBpm)
    }

    @Test fun `a stop at a light does not break a ride, a sitting heart rate is no ride`() {
        val bpm = IntArray(12) { 130 }.also { it[5] = 95 }
        assertEquals(12, ActivityDetector.detectRide(rows(*IntArray(12) { 0 }), heartRate(*bpm), nowAfter(12), light)!!.minutes)

        assertNull(ActivityDetector.detectRide(rows(*IntArray(15) { 0 }), heartRate(*IntArray(15) { 85 }), nowAfter(15), light))
    }

    @Test fun `an easy ride in the light zone is a ride`() {
        val found = ActivityDetector.detectRide(rows(*IntArray(12) { 2 }), heartRate(*IntArray(12) { 104 }), nowAfter(12), light)!!

        assertEquals(WorkoutSport.BIKING, found.sport)
        assertEquals(104, found.heartRateBpm)
    }

    @Test fun `a walk is no ride, and minutes without a heart rate are none either`() {
        assertNull(ActivityDetector.detectRide(rows(*IntArray(12) { 110 }), heartRate(*IntArray(12) { 130 }), nowAfter(12), light))

        // Power save: one sample every ten minutes.
        val sparse = heartRate(*IntArray(20) { 130 }).filter { (it.epochMillis - t0) % 600_000L == 0L }
        assertNull(ActivityDetector.detectRide(rows(*IntArray(20) { 0 }), sparse, nowAfter(20), light))
    }

    /** A row for every minute with steps; a minute of no steps has no row, as a real one has none. */
    private fun sparseRows(vararg stepsPerMinute: Int) = stepsPerMinute.toList().mapIndexedNotNull { i, steps ->
        WearLinkProtocol.StepMinute(t0 + i * 60_000L, steps).takeIf { steps > 0 }
    }

    @Test fun `a ride's boundaries, exactly the zone's bound and 29 steps and ten minutes count, one below does not`() {
        assertEquals(10, ActivityDetector.detectRide(rows(*IntArray(10) { 29 }), heartRate(*IntArray(10) { light }), nowAfter(10), light)!!.minutes)
        assertNull(ActivityDetector.detectRide(rows(*IntArray(10) { 4 }), heartRate(*IntArray(10) { light - 1 }), nowAfter(10), light))
        assertNull(ActivityDetector.detectRide(rows(*IntArray(10) { 30 }), heartRate(*IntArray(10) { 130 }), nowAfter(10), light))
        assertNull(ActivityDetector.detectRide(rows(*IntArray(9) { 4 }), heartRate(*IntArray(9) { 130 }), nowAfter(9), light))
    }

    @Test fun `a ride is told by minutes without a step row too`() {
        val found = ActivityDetector.detectRide(sparseRows(*IntArray(12) { 0 }), heartRate(*IntArray(12) { 130 }), nowAfter(12), light)!!

        assertEquals(12, found.minutes)
    }

    @Test fun `a minute that misses with many steps, or four in a row, break the ride`() {
        val steps = IntArray(12) { 4 }.also { it[5] = 90 }
        val bpm = IntArray(12) { 130 }.also { it[5] = 95 }
        // The minute with many steps breaks it: the six minutes after it are too few.
        assertNull(ActivityDetector.detectRide(rows(*steps), heartRate(*bpm), nowAfter(12), light))

        val four = IntArray(14) { 130 }.also { for (i in 5..8) it[i] = 95 }
        assertNull(ActivityDetector.detectRide(rows(*IntArray(14) { 0 }), heartRate(*four), nowAfter(14), light))
    }

    @Test fun `a stop of three minutes at a junction does not break a ride the movement backs, on the heart rate alone it does`() {
        val bpm = IntArray(14) { 130 }.also { for (i in 5..7) it[i] = 98 }
        val shaking = movement(*Array(14) { if (it in 5..7) MovementRhythm.Kind.OTHER else MovementRhythm.Kind.RIDE })
        assertEquals(14, ActivityDetector.detectRide(rows(*IntArray(14) { 0 }), heartRate(*bpm), nowAfter(14), light, shaking)!!.minutes)
        // A stop is one minute without the movement: the three break it, and the six after them are too few.
        assertNull(ActivityDetector.detectRide(rows(*IntArray(14) { 0 }), heartRate(*bpm), nowAfter(14), light))
    }

    private fun movement(vararg kinds: MovementRhythm.Kind) = kinds.mapIndexed { i, kind ->
        MovementMinute(t0 + i * 60_000L, kind, rhythm = 0.0, sdG = 0.2, shakeG = 0.3)
    }

    @Test fun `a ride the movement backs is offered after three minutes, on the heart rate alone it waits ten`() {
        val riding = movement(*Array(3) { MovementRhythm.Kind.RIDE })
        val found = ActivityDetector.detectRide(rows(*IntArray(3) { 0 }), heartRate(*IntArray(3) { 120 }), nowAfter(3), light, riding)!!
        assertEquals(t0, found.startMillis)
        assertEquals(3, found.minutes)

        assertNull(ActivityDetector.detectRide(rows(*IntArray(2) { 0 }), heartRate(*IntArray(2) { 120 }), nowAfter(2), light, riding))
        assertNull(ActivityDetector.detectRide(rows(*IntArray(9) { 0 }), heartRate(*IntArray(9) { 120 }), nowAfter(9), light))
        // Two of six minutes shaken are too few to back it.
        val partly = movement(*Array(6) { if (it < 2) MovementRhythm.Kind.RIDE else MovementRhythm.Kind.OTHER })
        assertNull(ActivityDetector.detectRide(rows(*IntArray(6) { 0 }), heartRate(*IntArray(6) { 120 }), nowAfter(6), light, partly))
    }

    @Test fun `minutes whose arm swing was a walk are a walk whatever steps the late counter spread over them`() {
        // A dozing watch's counter reported late, and its steps were spread evenly: 75 a minute.
        val steps = rows(*IntArray(12) { 75 })
        assertNull(ActivityDetector.detect(steps, nowAfter(12)))

        val found = ActivityDetector.detect(steps, nowAfter(12), movement(*Array(12) { MovementRhythm.Kind.WALK }))!!
        assertEquals(WorkoutSport.WALKING, found.sport)
        assertEquals(12, found.minutes)
    }

    @Test fun `minutes that ran are a run, though their steps were spread low`() {
        val found = ActivityDetector.detect(rows(*IntArray(9) { 100 }), nowAfter(9), movement(*Array(9) { MovementRhythm.Kind.RUN }))!!
        assertEquals(WorkoutSport.RUNNING, found.sport)
    }

    @Test fun `a minute of no movement told ends a walk the steps alone would not have ended`() {
        val kinds = Array(12) { MovementRhythm.Kind.WALK }.also { it[5] = MovementRhythm.Kind.OTHER; it[6] = MovementRhythm.Kind.OTHER }
        val found = ActivityDetector.detect(rows(*IntArray(12) { 60 }), nowAfter(12), movement(*kinds))
        assertNull("five walking minutes after the break are too few", found)
    }

    @Test fun `a ride's shaking lets a lower heart rate count, never the walk's swing`() {
        val bpm = IntArray(12) { light - 5 }
        assertNull(ActivityDetector.detectRide(rows(*IntArray(12) { 0 }), heartRate(*bpm), nowAfter(12), light))
        val found = ActivityDetector.detectRide(rows(*IntArray(12) { 0 }), heartRate(*bpm), nowAfter(12), light, movement(*Array(12) { MovementRhythm.Kind.RIDE }))
        assertEquals(12, found!!.minutes)

        val walking = ActivityDetector.detectRide(rows(*IntArray(12) { 0 }), heartRate(*IntArray(12) { 130 }), nowAfter(12), light, movement(*Array(12) { MovementRhythm.Kind.WALK }))
        assertNull(walking)
    }

    @Test fun `a walk told by its movement does not end while the arm still swings`() {
        val now = nowAfter(10)
        val kinds = movement(*Array(10) { MovementRhythm.Kind.WALK })
        assertFalse(ActivityDetector.ended(WorkoutSport.WALKING, rows(*IntArray(10) { 10 }), emptyList(), now, null, kinds))
        assertTrue(ActivityDetector.ended(WorkoutSport.WALKING, rows(*IntArray(10) { 10 }), emptyList(), now, null))
    }

    @Test fun `a walk ends when five minutes in a row have too few steps, one active minute among them keeps it going`() {
        val still = rows(*IntArray(10) { 105 }, 0, 0, 0, 0, 0)
        assertTrue(ActivityDetector.ended(WorkoutSport.WALKING, still, emptyList(), nowAfter(15), null))

        val pausing = rows(*IntArray(10) { 105 }, 0, 0, 80, 0, 0)
        assertFalse(ActivityDetector.ended(WorkoutSport.WALKING, pausing, emptyList(), nowAfter(15), null))
    }

    @Test fun `an ended workout is cut at the start of its five idle minutes`() {
        // Ten minutes of walking from t0, then five idle ones: the look half a minute into the sixteenth.
        assertEquals(t0 + 10 * 60_000L, ActivityDetector.stoppedAt(nowAfter(15)))
    }

    @Test fun `a ride ends when the heart rate stays under the zone for five minutes, and never without zones`() {
        val resting = heartRate(*IntArray(10) { 130 }, 90, 90, 90, 90, 90)
        assertTrue(ActivityDetector.ended(WorkoutSport.BIKING, emptyList(), resting, nowAfter(15), light))
        assertFalse(ActivityDetector.ended(WorkoutSport.BIKING, emptyList(), resting, nowAfter(15), null))

        val stopLight = heartRate(*IntArray(10) { 130 }, 90, 90, 125, 90, 90)
        assertFalse(ActivityDetector.ended(WorkoutSport.BIKING, emptyList(), stopLight, nowAfter(15), light))
    }

    @Test fun `a ride ends when the wearer walks off the bike with the heart rate still up`() {
        val up = heartRate(*IntArray(15) { 130 })
        val walking = rows(*IntArray(10) { 0 }, *IntArray(5) { 60 })
        assertTrue(ActivityDetector.ended(WorkoutSport.BIKING, walking, up, nowAfter(15), light))
        // A few steps at a light, or a bumpy road, are not a walk.
        val bumpy = rows(*IntArray(10) { 0 }, *IntArray(5) { 10 })
        assertFalse(ActivityDetector.ended(WorkoutSport.BIKING, bumpy, up, nowAfter(15), light))
        // One walking minute among riding ones does not end it.
        val oneWalk = rows(*IntArray(12) { 0 }, 60, 0, 0)
        assertFalse(ActivityDetector.ended(WorkoutSport.BIKING, oneWalk, up, nowAfter(15), light))
    }

    @Test fun `minutes of strokes with rests at the edge are a swim, offered after ten`() {
        val kinds = Array(12) { MovementRhythm.Kind.SWIM }.also { it[4] = MovementRhythm.Kind.OTHER; it[5] = MovementRhythm.Kind.OTHER }
        val found = ActivityDetector.detectSwim(movement(*kinds), nowAfter(12))!!
        assertEquals(WorkoutSport.SWIMMING_POOL, found.sport)
        assertEquals(12, found.minutes)
        assertNull("nine minutes are too few", ActivityDetector.detectSwim(movement(*Array(9) { MovementRhythm.Kind.SWIM }), nowAfter(9)))
    }

    @Test fun `a swim that is mostly rest is none`() {
        // Ten minutes from the first stroke to the last, four of them strokes.
        val kinds = Array(10) { MovementRhythm.Kind.OTHER }.also { for (i in listOf(0, 3, 6, 9)) it[i] = MovementRhythm.Kind.SWIM }
        assertNull(ActivityDetector.detectSwim(movement(*kinds), nowAfter(10)))
    }

    @Test fun `a ride found by its shaking's allowance is kept going by it too`() {
        // Under the zone by less than the allowance, the wrist shaking as on a bike.
        val easy = heartRate(*IntArray(15) { light - RIDE_ALLOWANCE_TEST })
        val shaking = movement(*Array(15) { MovementRhythm.Kind.RIDE })
        assertFalse(ActivityDetector.ended(WorkoutSport.BIKING, emptyList(), easy, nowAfter(15), light, shaking))
        assertTrue(ActivityDetector.ended(WorkoutSport.BIKING, emptyList(), easy, nowAfter(15), light))
    }

    @Test fun `a rest of three minutes breaks a swim, and five without a stroke end one`() {
        val kinds = Array(14) { MovementRhythm.Kind.SWIM }.also { for (i in 5..7) it[i] = MovementRhythm.Kind.OTHER }
        assertNull(ActivityDetector.detectSwim(movement(*kinds), nowAfter(14)))

        val resting = movement(*Array(10) { if (it < 5) MovementRhythm.Kind.SWIM else MovementRhythm.Kind.OTHER })
        assertTrue(ActivityDetector.ended(WorkoutSport.SWIMMING_POOL, emptyList(), emptyList(), nowAfter(10), null, resting))
        assertFalse(ActivityDetector.ended(WorkoutSport.SWIMMING_POOL, emptyList(), emptyList(), nowAfter(8), null, resting))
    }

    @Test fun `a high pulse on a still wrist is no ride, and a still wrist ends one`() {
        // A night whose pulse the sensor read at double its rate: 115 bpm, no steps, the wrist at rest.
        val asleep = (0 until 25).map { MovementMinute(t0 + it * 60_000L, MovementRhythm.Kind.OTHER, rhythm = 0.1, sdG = 0.004, shakeG = 0.006) }
        assertNull(ActivityDetector.detectRide(rows(*IntArray(25) { 0 }), heartRate(*IntArray(25) { 115 }), nowAfter(25), light, asleep))
        assertTrue(ActivityDetector.ended(WorkoutSport.BIKING, emptyList(), heartRate(*IntArray(25) { 115 }), nowAfter(25), light, asleep))

        val pedalling = asleep.map { it.copy(sdG = 0.15, shakeG = 0.2) }
        assertEquals(25, ActivityDetector.detectRide(rows(*IntArray(25) { 0 }), heartRate(*IntArray(25) { 115 }), nowAfter(25), light, pedalling)!!.minutes)
    }

    @Test fun `the run at the end of a long walk is found from where it began`() {
        val steps = IntArray(30) { 110 } + IntArray(8) { 165 }

        assertEquals(WorkoutSport.WALKING, ActivityDetector.detect(rows(*steps), nowAfter(38))!!.sport)
        val run = ActivityDetector.detectRun(rows(*steps), nowAfter(38))!!
        assertEquals(t0 + 30 * 60_000L, run.startMillis)
        assertEquals(8, run.minutes)
    }

    @Test fun `three minutes of a run's cadence end a ride, a walk needs a run's eight`() {
        val steps = IntArray(20) { 5 } + IntArray(3) { 165 }

        val next = ActivityDetector.takeover(WorkoutSport.BIKING, rows(*steps), nowAfter(23))!!
        assertEquals(t0 + 20 * 60_000L, next.startMillis)
        assertNull(ActivityDetector.takeover(WorkoutSport.WALKING, rows(*(IntArray(20) { 110 } + IntArray(3) { 165 })), nowAfter(23)))
        assertNull("a run ends nothing", ActivityDetector.takeover(WorkoutSport.RUNNING, rows(*steps), nowAfter(23)))
    }

    private companion object {
        /** Inside [ActivityDetector.RIDE_SHAKE_BPM_ALLOWANCE]. */
        const val RIDE_ALLOWANCE_TEST = 5
    }
    @Test fun `a stroll at eighty-five steps a minute is a walk`() {
        assertEquals(WorkoutSport.WALKING, ActivityDetector.detect(rows(*IntArray(12) { 85 }), nowAfter(12))!!.sport)
    }

    @Test fun `the run at the end of a long walk is found from where it began`() {
        val steps = IntArray(30) { 110 } + IntArray(8) { 165 }

        assertEquals(WorkoutSport.WALKING, ActivityDetector.detect(rows(*steps), nowAfter(38))!!.sport)
        val run = ActivityDetector.detectRun(rows(*steps), nowAfter(38))!!
        assertEquals(t0 + 30 * 60_000L, run.startMillis)
        assertEquals(8, run.minutes)
    }

    @Test fun `three minutes of a run's cadence end a ride, a walk needs a run's eight`() {
        val steps = IntArray(20) { 5 } + IntArray(3) { 165 }

        val next = ActivityDetector.takeover(WorkoutSport.BIKING, rows(*steps), nowAfter(23))!!
        assertEquals(t0 + 20 * 60_000L, next.startMillis)
        assertNull(ActivityDetector.takeover(WorkoutSport.WALKING, rows(*(IntArray(20) { 110 } + IntArray(3) { 165 })), nowAfter(23)))
        assertNull("a run ends nothing", ActivityDetector.takeover(WorkoutSport.RUNNING, rows(*steps), nowAfter(23)))
    }
}
