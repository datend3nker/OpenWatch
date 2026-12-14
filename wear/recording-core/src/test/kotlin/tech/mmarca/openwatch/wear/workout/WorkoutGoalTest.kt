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
    fun `a pace goal is met only when the distance came within the time`() {
        val goal = WorkoutGoal.Pace(metres = 5_000, seconds = 1_500)
        assertTrue(goal.isMet(snapshot(seconds = 1_480, metres = 5_000)))
        assertFalse(goal.isMet(snapshot(seconds = 2_400, metres = 5_000)))
        val watch = GoalWatch(goal)
        assertFalse(watch.reachedAt(snapshot(seconds = 2_400, metres = 5_000)))
        assertEquals("pace:5000:1500", watch.header())
    }

    @Test
    fun `a zone goal is never met or missed, its header has no mark`() {
        val watch = GoalWatch(WorkoutGoal.Zone(2))
        assertFalse(watch.reachedAt(snapshot(seconds = 3_600)))
        assertFalse(WorkoutGoal.Zone(2).hasVerdict)
        assertEquals("zone:2", watch.header())
        assertNull(GoalWatch(WorkoutGoal.Open).header())
    }

    @Test
    fun `a goal met is marked in the header, and one met before a restart stays met`() {
        val watch = GoalWatch(WorkoutGoal.Time(60))
        watch.reachedAt(snapshot(seconds = 60))
        assertEquals("time:60!", watch.header())
        assertFalse(GoalWatch(WorkoutGoal.Time(60), reached = true).reachedAt(snapshot(seconds = 61)))
    }

    @Test
    fun `a goal out of bounds from another app is open`() {
        assertEquals(WorkoutGoal.Open, WorkoutGoal.fromId("interval:999999:999999:999999"))
        assertEquals(WorkoutGoal.Open, WorkoutGoal.fromId("time:999999"))
        assertEquals(WorkoutGoal.Open, WorkoutGoal.fromId("zone:6"))
        assertEquals(WorkoutGoal.Open, WorkoutGoal.fromId("open"))
        assertEquals(WorkoutGoal.Interval(3_600, 3_600, 100), WorkoutGoal.fromId("interval:3600:3600:100"))
    }

    @Test
    fun `the zone guard starts over after a gap in the readings, and lets the rate climb at first`() {
        val guard = ZoneGuard(lowerBpm = 120, upperBpm = 140)
        assertNull(guard.check(0, 150, activeSeconds = 600))
        assertNull(guard.check(10_000, null, activeSeconds = 600))
        // Outside again after the pause: the settle time counts from here.
        assertNull(guard.check(600_000, 150, activeSeconds = 610))
        assertEquals(ZoneGuard.Drift.TOO_HIGH, guard.check(615_000, 150, activeSeconds = 625))

        val starting = ZoneGuard(lowerBpm = 120, upperBpm = 140)
        assertNull(starting.check(0, 90, activeSeconds = 0))
        assertNull(starting.check(20_000, 90, activeSeconds = 20))
        assertNull(starting.check(200_000, 100, activeSeconds = 200))
        assertEquals(ZoneGuard.Drift.TOO_LOW, starting.check(215_000, 100, activeSeconds = 215))
    }

    @Test
    fun `no heart rate gives no nudge`() {
        assertNull(ZoneGuard(120, 140).check(100_000, null))
    }
}
