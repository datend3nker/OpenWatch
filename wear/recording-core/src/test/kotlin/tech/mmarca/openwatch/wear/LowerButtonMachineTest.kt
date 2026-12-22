package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.wear.LowerButtonMachine.Action
import tech.mmarca.openwatch.wear.LowerButtonMachine.Phase

/** The lower button's presses, with the clock a number the test moves. */
class LowerButtonMachineTest {

    private val machine = LowerButtonMachine()

    private fun tap(phase: Phase, at: Long = 0, held: Long = 100): Action? {
        machine.down(at, phase)
        return machine.up(at + held)
    }

    @Test
    fun `a tap while recording turns to the next page`() = assertEquals(Action.NEXT_PAGE, tap(Phase.RECORDING))

    @Test
    fun `a tap while paused resumes`() = assertEquals(Action.RESUME, tap(Phase.PAUSED))

    @Test
    fun `a tap on the summary is done, a tap at the recovery question measures, a tap at the end question closes it`() {
        assertEquals(Action.DONE, tap(Phase.SUMMARY))
        assertEquals(Action.MEASURE_RECOVERY, tap(Phase.ASKING))
        assertEquals(Action.CLOSE_QUESTION, tap(Phase.CONFIRMING))
    }

    @Test
    fun `a press just under the ring delay is still a tap`() =
        assertEquals(Action.NEXT_PAGE, tap(Phase.RECORDING, held = LowerButtonMachine.RING_DELAY_MILLIS - 1))

    @Test
    fun `holding while recording pauses once the hold time is reached, not before`() {
        val hold = machine.down(1_000, Phase.RECORDING)!!
        assertEquals(Action.PAUSE, hold.action)
        assertNull(machine.due(1_000 + LowerButtonMachine.PAUSE_HOLD_MILLIS - 1))
        assertEquals(Action.PAUSE, machine.due(1_000 + LowerButtonMachine.PAUSE_HOLD_MILLIS))
        assertNull("fires once", machine.due(1_000 + LowerButtonMachine.PAUSE_HOLD_MILLIS + 50))
        assertNull("the release after the fire does nothing", machine.up(1_000 + LowerButtonMachine.PAUSE_HOLD_MILLIS + 400))
        assertNull(machine.hold)
    }

    @Test
    fun `holding while paused ends the workout, and only after the longer hold`() {
        machine.down(0, Phase.PAUSED)
        assertNull(machine.due(LowerButtonMachine.PAUSE_HOLD_MILLIS))
        assertEquals(Action.END, machine.due(LowerButtonMachine.END_HOLD_MILLIS))
    }

    @Test
    fun `letting go between the ring and the deadline cancels`() {
        machine.down(0, Phase.PAUSED)
        assertNull(machine.up(LowerButtonMachine.END_HOLD_MILLIS - 1))
        assertNull("nothing left over", machine.due(LowerButtonMachine.END_HOLD_MILLIS))
        assertNull(machine.hold)
    }

    @Test
    fun `a hold whose deadline timer was late still fires when the button is let go`() {
        machine.down(0, Phase.RECORDING)
        assertEquals(Action.PAUSE, machine.up(LowerButtonMachine.PAUSE_HOLD_MILLIS + 200))
    }

    @Test
    fun `the ring is empty until its delay, then fills to full at the deadline`() {
        val hold = machine.down(5_000, Phase.PAUSED)!!
        assertEquals(0f, hold.progress(5_000), 0f)
        assertEquals(0f, hold.progress(5_000 + LowerButtonMachine.RING_DELAY_MILLIS), 0f)
        val middle = (hold.ringFromMillis + hold.deadlineMillis) / 2
        assertEquals(0.5f, hold.progress(middle), 0.001f)
        assertEquals(1f, hold.progress(hold.deadlineMillis + 10), 0f)
    }

    @Test
    fun `key repeats of a button already down do not restart the hold`() {
        val first = machine.down(0, Phase.PAUSED)
        assertEquals(first, machine.down(700, Phase.PAUSED))
        assertEquals(Action.END, machine.due(LowerButtonMachine.END_HOLD_MILLIS))
    }

    @Test
    fun `a phase that changes during a hold does not give the new phase a second action`() {
        machine.down(0, Phase.RECORDING)
        assertEquals(Action.PAUSE, machine.due(LowerButtonMachine.PAUSE_HOLD_MILLIS))
        // Still held, now paused: the end hold must not start from this press.
        machine.down(LowerButtonMachine.PAUSE_HOLD_MILLIS + 100, Phase.PAUSED)
        assertNull(machine.due(LowerButtonMachine.END_HOLD_MILLIS + 100))
        assertNull(machine.up(LowerButtonMachine.END_HOLD_MILLIS + 200))
    }

    @Test
    fun `the summary and the end question take any length of press as a tap`() {
        assertEquals(Action.DONE, tap(Phase.SUMMARY, held = 3_000))
        assertEquals(Action.CLOSE_QUESTION, tap(Phase.CONFIRMING, held = 3_000))
    }

    @Test
    fun `holding at the recovery question skips it`() {
        machine.down(0, Phase.ASKING)
        assertEquals(Action.SKIP_RECOVERY, machine.due(LowerButtonMachine.SKIP_HOLD_MILLIS))
    }

    @Test
    fun `a cancelled press does nothing and the next press starts clean`() {
        machine.down(0, Phase.RECORDING)
        machine.cancel()
        assertNull(machine.up(50))
        assertNotNull(machine.down(10_000, Phase.RECORDING))
    }

    @Test
    fun `an up without a down does nothing`() = assertNull(machine.up(10))
}

/** The tap pair: the first tap turns the page at once, a second one soon after is "next stage". */
class LowerButtonMachineDoubleTapTest {
    private val machine = LowerButtonMachine()

    private fun tap(phase: LowerButtonMachine.Phase, at: Long, held: Long = 80): LowerButtonMachine.Action? {
        machine.down(at, phase)
        return machine.up(at + held)
    }

    private val rec = LowerButtonMachine.Phase.RECORDING

    @Test
    fun `a single tap is next page at once, not delayed`() =
        assertEquals(LowerButtonMachine.Action.NEXT_PAGE, tap(rec, 0))

    @Test
    fun `a second tap inside the window is next stage`() {
        assertEquals(LowerButtonMachine.Action.NEXT_PAGE, tap(rec, 0))
        assertEquals(LowerButtonMachine.Action.NEXT_STAGE, tap(rec, 80 + LowerButtonMachine.DOUBLE_TAP_WINDOW_MILLIS))
    }

    @Test
    fun `a second tap after the window is a page turn again`() {
        tap(rec, 0)
        assertEquals(LowerButtonMachine.Action.NEXT_PAGE, tap(rec, 80 + LowerButtonMachine.DOUBLE_TAP_WINDOW_MILLIS + 1))
    }

    @Test
    fun `a third tap right after a pair starts over as a page turn`() {
        tap(rec, 0)
        tap(rec, 200)
        assertEquals(LowerButtonMachine.Action.NEXT_PAGE, tap(rec, 400))
    }

    @Test
    fun `the second press held becomes the pause hold, not a stage`() {
        tap(rec, 0)
        machine.down(200, rec)
        assertEquals(LowerButtonMachine.Action.PAUSE, machine.due(200 + LowerButtonMachine.PAUSE_HOLD_MILLIS))
        assertNull(machine.up(200 + LowerButtonMachine.PAUSE_HOLD_MILLIS + 10))
    }

    @Test
    fun `no pair while paused or after a cancel`() {
        tap(rec, 0)
        assertEquals(LowerButtonMachine.Action.RESUME, tap(LowerButtonMachine.Phase.PAUSED, 200))
        tap(rec, 1_000)
        machine.cancel()
        assertEquals(LowerButtonMachine.Action.NEXT_PAGE, tap(rec, 1_200))
    }

    @Test
    fun `a lost release does not break the pair window`() {
        tap(rec, 0)
        machine.forgetPress()
        assertEquals(LowerButtonMachine.Action.NEXT_STAGE, tap(rec, 200))
    }
}
