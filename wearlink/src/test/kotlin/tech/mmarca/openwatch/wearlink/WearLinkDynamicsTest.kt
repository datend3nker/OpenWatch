package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WearLinkDynamicsTest {

    private val minute = WearLinkDynamicsMinute(
        epochMillis = 1_796_138_237_074,
        workoutStartMillis = 1_796_138_177_074,
        steps = 148,
        cadence10 = 1_495,
        stepCv10 = 34,
        contact10 = 2_425,
        flight10 = 1_602,
        impact100 = 545,
        swing10 = 426,
        tilt10 = 690,
        impactAsymmetry10 = 97,
        contactAsymmetry10 = null,
    )

    @Test
    fun `a minute survives the line`() {
        val line = WearLinkDynamics.format(minute)
        assertEquals("RD 1796138237074 1796138177074 148 1495 34 2425 1602 545 426 690 97 -", line)
        assertEquals(minute, WearLinkDynamics.parse(line))
    }

    @Test
    fun `a minute without its estimates keeps them none`() {
        val bare = minute.copy(contact10 = null, flight10 = null, swing10 = null, tilt10 = null, impactAsymmetry10 = null)
        assertEquals(bare, WearLinkDynamics.parse(WearLinkDynamics.format(bare)))
    }

    @Test
    fun `fields after the known ones are ignored`() {
        assertEquals(minute, WearLinkDynamics.parse(WearLinkDynamics.format(minute) + " 7 x"))
    }

    @Test
    fun `a malformed or implausible line is refused`() {
        val good = WearLinkDynamics.format(minute)
        assertNull(WearLinkDynamics.parse(good.replace(" 690 ", " x ")))
        assertNull(WearLinkDynamics.parse(good.replace(" 148 ", " 0 ")))
        assertNull(WearLinkDynamics.parse(good.substringBeforeLast(' ')))
        assertNull(WearLinkDynamics.parse(good.replaceFirst("RD", "WR")))
        // A minute before its workout's start.
        assertNull(WearLinkDynamics.parse(WearLinkDynamics.format(minute.copy(workoutStartMillis = minute.epochMillis + 1))))
    }
}
