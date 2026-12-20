package tech.mmarca.openwatch.devices.wearos

import java.io.File
import java.time.Instant
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.EstimatedSleepSession
import tech.mmarca.healthcalculations.insights.EstimatedStage
import tech.mmarca.healthcalculations.insights.EstimatedStageSpan
import tech.mmarca.healthcalculations.insights.WearNap
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason
import tech.mmarca.openwatch.devices.core.naps.NapCandidate
import tech.mmarca.openwatch.devices.core.naps.NapState

class NapCandidateLogTest {
    private val dir = Files.createTempDirectory("naplog").toFile().also { it.deleteOnExit() }
    private val file = File(dir, "nap-candidates.csv")
    private var on = false
    private val log = NapCandidateLog(file) { on }

    private fun candidate(id: Int): NapCandidate {
        val from = Instant.parse("2030-02-03T13:10:00Z")
        val to = from.plusSeconds(40 * 60)
        val session = EstimatedSleepSession(
            from, to, false, listOf(EstimatedStageSpan(from, to, EstimatedStage.LIGHT)), 40, 0, 0, 0.6f, 0.6f,
        )
        val r = NapReason(
            WearNap(session), 70f, 8f, true, 58f, 0.9f, 1.5f, 3, 0.55f, listOf(0.1f, 0.2f, 0.3f), 0.85f, 9f, null,
        )
        return NapCandidate(id, "watch-a", r, 3600)
    }

    @Test fun `nothing is written while the setting is off`() {
        log.onState(candidate(1), NapState.UNANSWERED)
        assertFalse(file.exists())
    }

    @Test fun `a line holds hours and evidence and no date`() {
        on = true
        log.onState(candidate(1), NapState.YES)
        val lines = file.readLines()
        assertEquals(NapCandidateLog.HEADER, lines[0])
        assertEquals("1,14,14,40,yes,0.55,0.85,0.90,0.10,0.20,0.30,9.00,8.00,,1.50,3,1,0", lines[1])
        assertFalse(lines.drop(1).any { it.contains("2030") })
    }

    @Test fun `the file is bounded and the oldest lines go`() {
        on = true
        repeat(NapCandidateLog.MAX_LINES + 400) { log.onState(candidate(it), NapState.UNANSWERED) }
        val lines = file.readLines()
        assertTrue(lines.size <= NapCandidateLog.MAX_LINES + 1)
        assertEquals(NapCandidateLog.HEADER, lines[0])
        assertTrue(lines.last().startsWith("${NapCandidateLog.MAX_LINES + 399},"))
    }
}
