package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLinkFastingTest {
    private val hour = 3_600_000L
    private val base = 1_900_000_000_000L

    private fun assemble(parts: List<WearLinkFasting.Request.PlanPart>): WearLinkFasting.Plan {
        val assembler = WearLinkFasting.PlanAssembler()
        var plan: WearLinkFasting.Plan? = null
        for (part in parts) {
            val line = WearLinkProtocol.formatRequest(WearLinkProtocol.Request.Fasting(part))
            assertTrue(line.length <= WearLinkProtocol.MAX_LINE_LENGTH)
            val parsed = (WearLinkProtocol.parseRequest(line) as WearLinkProtocol.Request.Fasting).request
            val step = assembler.add(parsed as WearLinkFasting.Request.PlanPart)
            if (step is WearLinkFasting.PlanAssembler.Step.Done) plan = step.plan else assertEquals(WearLinkFasting.PlanAssembler.Step.More, step)
        }
        return plan!!
    }

    @Test
    fun `a full plan crosses in lines that fit`() {
        val plan = WearLinkFasting.Plan(
            windows = (0 until 14).map { WearLinkFasting.Window(base + it * 24 * hour, base + it * 24 * hour + 16 * hour) },
            label = "16:8 für dich",
            mealMillis = (0 until 64).map { base + it * hour },
            drinkMillis = (0 until 128).map { base + it * hour / 2 },
            absorbedMillis = base + 1,
        )
        assertEquals(plan, assemble(WearLinkFasting.planParts(plan)))
    }

    @Test
    fun `an empty plan is one line and clears`() {
        assertEquals(WearLinkFasting.Plan(), assemble(WearLinkFasting.planParts(WearLinkFasting.Plan(label = "16:8"))))
        val absorbed = WearLinkFasting.Plan(absorbedMillis = base)
        assertEquals(absorbed, assemble(WearLinkFasting.planParts(absorbed)))
    }

    @Test
    fun `overlapping and impossible windows are dropped`() {
        val plan = WearLinkFasting.Plan(
            windows = listOf(
                WearLinkFasting.Window(base, base + 16 * hour),
                WearLinkFasting.Window(base + hour, base + 2 * hour),
                WearLinkFasting.Window(base + 20 * hour, base + 20 * hour),
                WearLinkFasting.Window(base + 24 * hour, base + 100 * hour),
            ),
        )
        assertEquals(listOf(WearLinkFasting.Window(base, base + 16 * hour)), plan.valid().windows)
    }

    @Test
    fun `a part out of order is refused`() {
        val parts = WearLinkFasting.planParts(WearLinkFasting.Plan(listOf(WearLinkFasting.Window(base, base + hour)), "x"))
        assertEquals(WearLinkFasting.PlanAssembler.Step.Refused, WearLinkFasting.PlanAssembler().add(parts[1]))
    }

    @Test
    fun `events and acks read back, bad ones do not`() {
        val event = WearLinkFasting.Event("0f8b6c1e-1c2d-4a5b-9e8f-001122334455", WearLinkFasting.Action.BREAK, base)
        assertEquals(event, WearLinkFasting.parseEvent(WearLinkFasting.formatEvent(event)))
        assertNull(WearLinkFasting.parseEvent("FE not/an/id B $base"))
        assertNull(WearLinkFasting.parseEvent("FE a Q $base"))
        val ids = List(WearLinkFasting.ACK_PER_LINE) { "a".repeat(64) }
        val line = WearLinkFasting.format(WearLinkFasting.Request.Ack(ids))
        assertTrue(line.length <= WearLinkProtocol.MAX_LINE_LENGTH)
        assertEquals(WearLinkFasting.Request.Ack(ids), WearLinkFasting.parse(line))
    }
}
