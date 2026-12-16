package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wear.workout.WorkoutPlans
import tech.mmarca.openwatch.wearlink.WearLinkPlans

class WorkoutPlansTest {

    private val prefs = FakeSharedPreferences()
    private fun plan(name: String, goal: String = "steps:d2000:d3000p240-299") = WearLinkPlans.Plan(name, goal)
    private fun put(slot: Int, plan: WearLinkPlans.Plan) = WearLinkPlans.Line.Put(slot, plan)

    @Test
    fun `plans keep their slots across a restart`() {
        val plans = WorkoutPlans(prefs)
        assertTrue(plans.apply(put(0, plan("A"))))
        assertTrue(plans.apply(put(1, plan("B", "steps:t600"))))

        assertEquals(listOf("A", "B"), WorkoutPlans(prefs).all().map { it.name })
    }

    @Test
    fun `a keep removes the slots from its count on`() {
        val plans = WorkoutPlans(prefs)
        (0..2).forEach { plans.apply(put(it, plan("P$it"))) }

        plans.apply(WearLinkPlans.Line.Keep(1))

        assertEquals(listOf("P0"), plans.all().map { it.name })
        plans.apply(WearLinkPlans.Line.Keep(0))
        assertTrue(plans.all().isEmpty())
    }

    @Test
    fun `a put replaces the plan in its slot`() {
        val plans = WorkoutPlans(prefs)
        plans.apply(put(0, plan("Old")))
        plans.apply(put(0, plan("New", "steps:d1000")))

        assertEquals(listOf("New"), plans.all().map { it.name })
        assertEquals(1, plans.all().single().goal.steps.size)
    }

    @Test
    fun `a goal that is not a plan this watch reads is refused`() {
        val plans = WorkoutPlans(prefs)

        assertFalse(plans.apply(put(0, plan("Flat", "time:1800"))))
        assertFalse(plans.apply(put(0, plan("Zero", "steps:d0"))))
        assertTrue(plans.all().isEmpty())
    }
}
