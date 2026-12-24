package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.ShadowReference

class WearLinkShadowTest {
    /** A marathon as large as a reference gets. */
    private val reference = ShadowReference(
        distanceMeters = 42_195,
        durationSeconds = 14_000,
        pointDistanceMeters = List(200) { it * 212 },
        pointElapsedSeconds = List(200) { it * 70 },
        pointHeartRateBpm = List(200) { 140 + it % 20 },
        routeLatMicro = List(400) { 50_000_000 + it * 1000 },
        routeLonMicro = List(400) { -8_000_000 - it * 700 },
        targetImprovementPercent = 3,
        label = "2026-05-01",
    )

    private fun send(parts: List<WearLinkShadow.Part>): Pair<List<Boolean>, ShadowReference?> {
        val assembler = WearLinkShadow.Assembler()
        var taken: ShadowReference? = null
        val answers = parts.map { part ->
            val line = WearLinkShadow.format(part)
            assertTrue(line.toByteArray().size <= WearLinkProtocol.MAX_LINE_LENGTH)
            assembler.take(WearLinkShadow.parse(line)!!) { _, it -> taken = it }
        }
        return answers to taken
    }

    @Test
    fun `a reference arrives as it was sent, over as many lines as it takes`() {
        val (answers, taken) = send(WearLinkShadow.parts("ride-1", reference))

        assertTrue(answers.all { it })
        assertEquals(reference, taken)
    }

    @Test
    fun `the longest session id still fits each line`() {
        val (answers, taken) = send(WearLinkShadow.parts("ü".repeat(WearLinkWorkoutControl.MAX_SESSION_LENGTH), reference))

        assertTrue(answers.all { it })
        assertEquals(reference, taken)
    }

    @Test
    fun `a part that does not follow is refused and nothing is taken`() {
        val parts = WearLinkShadow.parts("ride-1", reference)

        val (answers, taken) = send(listOf(parts[0], parts[2]))

        assertFalse(answers.last())
        assertEquals(null, taken)
    }

    @Test
    fun `the live line carries the standing, and a line without one reads as before`() {
        val live = WearLinkWorkoutControl.Live(
            sessionId = "ride-1", elapsedSeconds = 60, heartRateBpm = 150, zone = 2, distanceMetres = 200,
            speedDecimetresPerSecond = 33, altitudeMetres = 100,
            shadow = WearLinkWorkoutControl.Shadow(-12, -40, paceDeltaSecPerKm = 9),
        )

        val read = WearLinkWorkoutControl.parseLive(WearLinkWorkoutControl.formatLive(live))

        assertEquals(live, read)
        assertEquals(live.copy(shadow = null), WearLinkWorkoutControl.parseLive(WearLinkWorkoutControl.formatLive(live.copy(shadow = null))))
    }
}
