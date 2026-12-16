package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLinkPlansTest {

    private val plan = WearLinkPlans.Plan("Intervalle 4:xx", "steps:d2000:d3000p240-299:d2000")

    @Test
    fun `a plan round-trips with its name, whatever the characters`() {
        val line = WearLinkPlans.formatPut(2, plan)
        assertEquals(WearLinkPlans.Line.Put(2, plan), WearLinkPlans.parse(line))
        assertEquals(WearLinkProtocol.Request.PlanLine(WearLinkPlans.Line.Put(2, plan)), WearLinkProtocol.parseRequest(line))
        assertEquals(line, WearLinkProtocol.formatRequest(WearLinkProtocol.Request.PlanLine(WearLinkPlans.Line.Put(2, plan))))
    }

    @Test
    fun `a plan for one workout type carries it, one for any carries none`() {
        val run = plan.copy(exerciseType = 56)
        val line = WearLinkPlans.formatPut(1, run)
        assertTrue(line.endsWith(" 56"))
        assertEquals(WearLinkPlans.Line.Put(1, run), WearLinkPlans.parse(line))
        assertEquals(4, WearLinkPlans.formatPut(1, plan).split(' ').size)
        assertNull(WearLinkPlans.parse(line.substringBeforeLast(' ') + " x"))
        assertNull(WearLinkPlans.parse(line.substringBeforeLast(' ') + " -2"))
    }

    @Test
    fun `a keep round-trips and takes no more than the slots there are`() {
        assertEquals(WearLinkPlans.Line.Keep(0), WearLinkPlans.parse(WearLinkPlans.formatKeep(0)))
        assertEquals(WearLinkPlans.Line.Keep(8), WearLinkPlans.parse("PLAN_KEEP 8"))
        assertNull(WearLinkPlans.parse("PLAN_KEEP 9"))
        assertNull(WearLinkPlans.parse("PLAN_KEEP -1"))
        assertNull(WearLinkPlans.parse("PLAN_KEEP 1 2"))
    }

    @Test
    fun `a line the watch must refuse is not a request`() {
        val name = WearLinkPlans.formatPut(0, plan).substringAfterLast(' ')
        assertNull(WearLinkPlans.parse("PLAN_PUT 8 ${plan.goal} $name"))
        assertNull(WearLinkPlans.parse("PLAN_PUT 0 time:1800 $name"))
        assertNull(WearLinkPlans.parse("PLAN_PUT 0 steps:x20 $name"))
        assertNull(WearLinkPlans.parse("PLAN_PUT 0 ${plan.goal} !!!"))
        assertNull(WearLinkPlans.parse("PLAN_PUT 0 ${plan.goal}"))
    }

    @Test
    fun `a name is one trimmed line of at most 24 characters`() {
        assertTrue(WearLinkPlans.Plan("x".repeat(24), plan.goal).isValid)
        assertFalse(WearLinkPlans.Plan("x".repeat(25), plan.goal).isValid)
        assertFalse(WearLinkPlans.Plan("", plan.goal).isValid)
        assertFalse(WearLinkPlans.Plan(" a", plan.goal).isValid)
        assertFalse(WearLinkPlans.Plan("a\nb", plan.goal).isValid)
    }

    @Test
    fun `the longest plan fits a line`() {
        val steps = (1..20).joinToString(":") { "d999999p999-999" }
        val longest = WearLinkPlans.Plan("あ".repeat(24), "steps:$steps")
        assertTrue(longest.isValid)
        assertTrue(WearLinkPlans.formatPut(7, longest).length <= WearLinkProtocol.MAX_LINE_LENGTH)
    }
}
