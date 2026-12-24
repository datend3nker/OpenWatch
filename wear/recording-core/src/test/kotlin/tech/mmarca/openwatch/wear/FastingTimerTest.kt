package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkFasting
import tech.mmarca.openwatch.wearlink.WearLinkFasting.Action

class FastingTimerTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val start = 1_900_000_000_000L

    private fun window(from: Long, hours: Long = 16) = WearLinkFasting.Window(from, from + hours * hour)
    private val plan = WearLinkFasting.Plan(
        windows = listOf(window(start), window(start + day)),
        label = "16:8",
        mealMillis = listOf(start + 17 * hour),
        drinkMillis = listOf(start + 2 * hour),
    )
    private val state = FastingTimer.withPlan(FastingState(), plan, start - hour)

    private fun FastingState.act(action: Action, at: Long, id: String = "$action$at") = FastingTimer.act(this, action, id, at)!!

    @Test
    fun `the plan alone says when to fast and when to eat`() {
        assertEquals(FastingView.NoPlan, FastingTimer.view(FastingState(), start))
        assertEquals(FastingView.Fasting(window(start)), FastingTimer.view(state, start + hour))
        assertEquals(FastingView.Eating(start + 16 * hour, start + day, true), FastingTimer.view(state, start + 17 * hour))
        assertEquals(FastingView.Eating(start + day + 16 * hour, null, true), FastingTimer.view(state, start + 3 * day))
    }

    @Test
    fun `breaking off ends the running fast only, and an old plan cannot bring it back`() {
        val broken = state.act(Action.BREAK, start + 5 * hour)
        val expected = FastingView.Eating(start + 5 * hour, start + day, true)
        assertEquals(expected, FastingTimer.view(broken, start + 6 * hour))
        val resent = FastingTimer.withPlan(FastingTimer.sent(broken, listOf("BREAK${start + 5 * hour}")), plan, start + 6 * hour)
        assertEquals(expected, FastingTimer.view(resent, start + 6 * hour))
        assertEquals(FastingView.Fasting(window(start + day)), FastingTimer.view(resent, start + day + hour))
    }

    @Test
    fun `a plan that took the action in is the only authority`() {
        val broken = FastingTimer.sent(state.act(Action.BREAK, start + 5 * hour, "b"), listOf("b"))
        val after = FastingTimer.withPlan(broken, plan.copy(absorbedMillis = start + 5 * hour), start + 6 * hour)
        assertTrue(after.actions.isEmpty())
        assertEquals(FastingView.Fasting(window(start)), FastingTimer.view(after, start + 6 * hour))
    }

    @Test
    fun `a fast started early runs the planned length and replaces what it overlaps`() {
        val at = start + 20 * hour
        val started = state.act(Action.START, at)
        assertEquals(FastingView.Fasting(window(at)), FastingTimer.view(started, at + hour))
        assertEquals(FastingView.Eating(at + 16 * hour, null, true), FastingTimer.view(started, at + 17 * hour))
    }

    @Test
    fun `a new plan that does not know of an early start does not move it`() {
        val at = start + 20 * hour
        val moved = plan.copy(windows = listOf(window(at - hour)))
        val after = FastingTimer.withPlan(state.act(Action.START, at), moved, at + hour)
        assertEquals(FastingView.Fasting(window(at)), FastingTimer.view(after, at + hour))
    }

    @Test
    fun `an action no phone has is never dropped for a newer one`() {
        var full = state
        repeat(WearLinkFasting.MAX_EVENTS) {
            val at = start + hour + it * 2
            full = full.act(if (it % 2 == 0) Action.BREAK else Action.START, if (it % 2 == 0) at else at + 1, "e$it")
        }
        assertNull(FastingTimer.act(full, Action.BREAK, "more", start + 2 * hour))
        val room = FastingTimer.act(FastingTimer.sent(full, listOf("e0")), Action.BREAK, "more", start + 2 * hour)!!
        assertEquals("e1", room.actions.first().event.id)
    }

    @Test
    fun `an action no phone has holds over a plan that claims a later time`() {
        val broken = state.act(Action.BREAK, start + 5 * hour)
        val after = FastingTimer.withPlan(broken, plan.copy(absorbedMillis = start + 6 * hour), start + 7 * hour)
        val broken5 = FastingView.Eating(start + 5 * hour, start + day, true)
        assertEquals(broken5, FastingTimer.view(after, start + 7 * hour))
        // The phone's receipt comes before its next plan: alone it must not bring the fast back.
        val received = FastingTimer.sent(after, after.unsent.map { it.id })
        assertEquals(broken5, FastingTimer.view(received, start + 7 * hour))
    }

    @Test
    fun `stop turns the timer and its reminders off until a plan made after it`() {
        val stopped = state.act(Action.STOP, start + hour, "x")
        assertEquals(FastingView.Stopped(true), FastingTimer.view(stopped, start + day + hour))
        assertTrue(FastingTimer.reminders(stopped, start).isEmpty())
        // The phone's empty plan from before it heard of the stop keeps a start possible.
        val cleared = FastingTimer.withPlan(FastingTimer.sent(stopped, listOf("x")), WearLinkFasting.Plan(), start + 2 * hour)
        assertEquals(FastingView.Stopped(true), FastingTimer.view(cleared, start + 2 * hour))
        val again = cleared.act(Action.START, start + 3 * hour)
        assertEquals(FastingView.Fasting(window(start + 3 * hour)), FastingTimer.view(again, start + 4 * hour))
        val renewed = FastingTimer.withPlan(cleared, plan.copy(absorbedMillis = start + hour), start + 3 * hour)
        assertEquals(FastingView.Fasting(window(start)), FastingTimer.view(renewed, start + 3 * hour))
    }

    @Test
    fun `an empty plan from the app turns everything off`() {
        val off = FastingTimer.withPlan(state, WearLinkFasting.Plan(), start + hour)
        assertEquals(FastingView.NoPlan, FastingTimer.view(off, start + hour))
    }

    @Test
    fun `a tap that makes no sense does nothing`() {
        assertNull(FastingTimer.act(state, Action.START, "a", start + hour))
        assertNull(FastingTimer.act(state, Action.BREAK, "a", start + 17 * hour))
        assertNull(FastingTimer.act(FastingState(), Action.STOP, "a", start))
    }

    @Test
    fun `reminders come in order, and the state survives the preferences`() {
        assertEquals(
            listOf(start + 2 * hour to FastingTimer.Reminder.DRINK, start + 17 * hour to FastingTimer.Reminder.MEAL),
            FastingTimer.reminders(state, start),
        )
        val used = FastingTimer.sent(state.act(Action.BREAK, start + hour, "b"), listOf("b")).act(Action.START, start + 2 * hour, "s")
        assertEquals(used, FastingTimer.decode(FastingTimer.encode(used)))
        assertEquals(listOf("s"), used.unsent.map { it.id })
    }

    @Test
    fun `the timer is offered while a fast runs or a next one is planned, not otherwise`() {
        val one = FastingTimer.withPlan(FastingState(), WearLinkFasting.Plan(windows = listOf(window(start))), start - hour)

        assertEquals(false, FastingTimer.planned(FastingState(), start))
        assertEquals(true, FastingTimer.planned(one, start - hour))
        assertEquals(true, FastingTimer.planned(one, start + hour))
        assertEquals(false, FastingTimer.planned(one, start + 17 * hour))

        val meal = WearLinkFasting.Plan(windows = listOf(window(start)), mealMillis = listOf(start + 17 * hour))
        val reminded = FastingTimer.withPlan(FastingState(), meal, start - hour)
        assertEquals(true, FastingTimer.planned(reminded, start + 16 * hour + hour / 2))
        assertEquals(false, FastingTimer.planned(reminded, start + 18 * hour))
    }
}
