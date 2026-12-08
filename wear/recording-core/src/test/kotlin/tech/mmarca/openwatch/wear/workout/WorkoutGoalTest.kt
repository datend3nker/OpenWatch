package tech.mmarca.openwatch.wear.workout

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

class WorkoutGoalTest {
    private fun snapshot(seconds: Long = 0, metres: Int? = null) = WorkoutSnapshot(
        activeSeconds = seconds, paused = false, distanceMetres = metres, speedMetresPerSecond = null,
        averageSpeedMetresPerSecond = null, steps = null, cadenceStepsPerMinute = null, ascentMetres = null,
        floors = null, heartRateBpm = null, averageHeartRateBpm = null, maxHeartRateBpm = null, waitingForFix = false,
    )

    @Test
    fun `a time goal reads active seconds`() {
        assertEquals(0.5, WorkoutGoal.Time(1800).progress(snapshot(seconds = 900))!!, 1e-9)
    }

    @Test
    fun `a distance goal reads metres and has none without a reading`() {
        assertEquals(0.5, WorkoutGoal.Distance(5000).progress(snapshot(metres = 2500))!!, 1e-9)
        assertNull(WorkoutGoal.Distance(5000).progress(snapshot()))
    }

    @Test
    fun `an open goal has no progress`() {
        assertNull(WorkoutGoal.Open.progress(snapshot(seconds = 99)))
    }

    @Test
    fun `an id round trips and anything else is open`() {
        assertEquals(WorkoutGoal.Time(1800), WorkoutGoal.fromId(WorkoutGoal.Time(1800).id))
        assertEquals(WorkoutGoal.Distance(10000), WorkoutGoal.fromId(WorkoutGoal.Distance(10000).id))
        assertEquals(WorkoutGoal.Open, WorkoutGoal.fromId("time:0"))
        assertEquals(WorkoutGoal.Open, WorkoutGoal.fromId("nonsense"))
        assertEquals(WorkoutGoal.Open, WorkoutGoal.fromId(null))
    }

    @Test
    fun `the goal is reached once`() {
        val watch = GoalWatch(WorkoutGoal.Time(60))
        assertFalse(watch.reachedAt(snapshot(seconds = 59)))
        assertTrue(watch.reachedAt(snapshot(seconds = 60)))
        assertFalse(watch.reachedAt(snapshot(seconds = 61)))
    }

    @Test
    fun `the zone guard nudges after the settle time, once, and again after a return`() {
        val guard = ZoneGuard(lowerBpm = 120, upperBpm = 140)
        assertNull(guard.check(0, 150))
        assertNull(guard.check(10_000, 150))
        assertEquals(ZoneGuard.Drift.TOO_HIGH, guard.check(15_000, 150))
        assertNull(guard.check(20_000, 150))
        assertNull(guard.check(21_000, 130))
        assertNull(guard.check(22_000, 100))
        assertEquals(ZoneGuard.Drift.TOO_LOW, guard.check(37_000, 100))
    }

    @Test
    fun `an interval goal walks through work and rest and ends on the last work period`() {
        val goal = WorkoutGoal.Interval(workSeconds = 60, restSeconds = 30, rounds = 2)
        assertEquals(150, goal.totalSeconds)
        assertEquals(WorkoutGoal.Interval.Phase(true, 1, 60, false), goal.phaseAt(0))
        assertEquals(WorkoutGoal.Interval.Phase(false, 1, 30, false), goal.phaseAt(60))
        assertEquals(WorkoutGoal.Interval.Phase(true, 2, 60, false), goal.phaseAt(90))
        assertTrue(goal.phaseAt(150).done)
        assertEquals(goal, WorkoutGoal.fromId(goal.id))
        assertEquals(WorkoutGoal.Open, WorkoutGoal.fromId("interval:60:0:2"))
    }

    @Test
    fun `a calorie goal reads the estimate and has none before it`() {
        val goal = WorkoutGoal.Calories(400)
        assertNull(goal.progress(snapshot()))
        assertEquals(0.5, goal.progress(snapshot().copy(activeKcal = 200.0))!!, 1e-9)
        assertEquals(goal, WorkoutGoal.fromId(goal.id))
    }

    @Test
    fun `a pace goal says how far ahead or behind the plan the wearer is`() {
        val goal = WorkoutGoal.Pace(metres = 10_000, seconds = 3_000)
        assertEquals(30, goal.aheadSeconds(snapshot(seconds = 270, metres = 1_000)))
        assertEquals(-30, goal.aheadSeconds(snapshot(seconds = 330, metres = 1_000)))
        assertNull(goal.aheadSeconds(snapshot(seconds = 60)))
        assertEquals(goal, WorkoutGoal.fromId(goal.id))
    }

    @Test
    fun `no heart rate gives no nudge`() {
        assertNull(ZoneGuard(120, 140).check(100_000, null))
    }
}
