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

    private val plan = WorkoutGoal.Steps(
        listOf(
            WorkoutGoal.Steps.Step(byDistance = true, amount = 2000),
            WorkoutGoal.Steps.Step(byDistance = true, amount = 3000, paceFast = 240, paceSlow = 299),
            WorkoutGoal.Steps.Step(byDistance = false, amount = 120),
        ),
    )

    @Test
    fun `a plan's id round trips and a bad one is open`() {
        assertEquals("steps:d2000:d3000p240-299:t120", plan.id)
        assertEquals(plan, WorkoutGoal.fromId(plan.id))
        for (id in listOf("steps", "steps:", "steps:d0", "steps:d2000p299-240", "steps:d2000p99-299", "steps:x5", "steps:t86401", "steps" + ":t60".repeat(21))) {
            assertEquals(id, WorkoutGoal.Open, WorkoutGoal.fromId(id))
        }
    }

    @Test
    fun `a step can hold a heart rate range, on a time or a distance, and a bad range is open`() {
        val hr = WorkoutGoal.Steps(
            listOf(
                WorkoutGoal.Steps.Step(byDistance = false, amount = 300, hrLow = 140, hrHigh = 155),
                WorkoutGoal.Steps.Step(byDistance = true, amount = 3000, hrLow = 95, hrHigh = 120),
            ),
        )
        assertEquals("steps:t300h140-155:d3000h95-120", hr.id)
        assertEquals(hr, WorkoutGoal.fromId(hr.id))
        assertTrue(hr.steps.all { it.hasHeartRate && it.hasTarget && !it.hasPace })
        for (id in listOf("steps:t300h155-140", "steps:t300h20-100", "steps:t300h100-300", "steps:t300h1-2", "steps:t300p240-299h140-155")) {
            assertEquals(id, WorkoutGoal.Open, WorkoutGoal.fromId(id))
        }
    }

    @Test
    fun `a plan moves to the next step when the distance or the time of one has passed`() {
        val tracker = StepsTracker(plan)
        val start = tracker.advance(snapshot(seconds = 0, metres = 0))
        assertEquals(0, start.index)
        assertEquals(2000, start.remaining)
        assertEquals(1, tracker.advance(snapshot(seconds = 600, metres = 2000)).index)
        val mid = tracker.advance(snapshot(seconds = 1000, metres = 3200))
        assertEquals(1, mid.index)
        assertEquals(1800, mid.remaining)
        val last = tracker.advance(snapshot(seconds = 1800, metres = 5000))
        assertEquals(2, last.index)
        assertEquals(120, last.remaining)
        // The time of the last step counts from the end of the one before, not from the start.
        assertEquals(60, tracker.advance(snapshot(seconds = 1860, metres = 5200)).remaining)
        val done = tracker.advance(snapshot(seconds = 1920, metres = 5400))
        assertTrue(done.done)
        assertNull(done.step)
    }

    @Test
    fun `a step by distance waits while there is no fix`() {
        val tracker = StepsTracker(plan)
        assertEquals(0, tracker.advance(snapshot(seconds = 900, metres = null)).index)
    }

    @Test
    fun `the pace guard nudges once after a settle and again only after a return`() {
        val guard = PaceGuard(fastest = 240, slowest = 299)
        assertNull(guard.check(0, 3.8))
        assertNull(guard.check(1_000, 2.5))
        assertEquals(PaceGuard.Drift.TOO_SLOW, guard.check(16_000, 2.5))
        assertNull(guard.check(30_000, 2.5))
        assertNull(guard.check(31_000, 3.8))
        assertNull(guard.check(32_000, 5.0))
        assertEquals(PaceGuard.Drift.TOO_FAST, guard.check(48_000, 5.0))
        assertNull(guard.check(49_000, null))
    }

    @Test
    fun `a plan is met only by its own reach, once`() {
        val watch = GoalWatch(plan)
        assertFalse(watch.reachedAt(snapshot(seconds = 99999, metres = 99999)))
        assertTrue(watch.reach())
        assertFalse(watch.reach())
        assertEquals(plan.id + "!", watch.header())
    }
}
