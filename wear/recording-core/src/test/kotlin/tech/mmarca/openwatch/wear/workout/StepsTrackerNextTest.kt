package tech.mmarca.openwatch.wear.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StepsTrackerNextTest {
    private val plan = WorkoutGoal.Steps(
        listOf(
            WorkoutGoal.Steps.Step(byDistance = true, amount = 2000),
            WorkoutGoal.Steps.Step(byDistance = false, amount = 120),
        ),
    )

    private fun snap(seconds: Long, metres: Int?) =
        WorkoutSnapshot(seconds, false, metres, null, null, null, null, null, null, null, null, null, waitingForFix = false)

    @Test
    fun `next counts the step as done and the following one starts from here`() {
        val tracker = StepsTracker(plan)
        assertEquals(0, tracker.advance(snap(100, 500)).index)

        val second = tracker.next(snap(200, 900))

        assertEquals(1, second.index)
        assertEquals(120, second.remaining)
        assertEquals(60, tracker.advance(snap(260, 1_000)).remaining)
    }

    @Test
    fun `next on the last step ends the plan, and again does nothing more`() {
        val tracker = StepsTracker(plan)
        tracker.next(snap(10, 100))
        assertTrue(tracker.next(snap(20, 150)).done)
        assertTrue(tracker.next(snap(30, 160)).done)
    }
}
