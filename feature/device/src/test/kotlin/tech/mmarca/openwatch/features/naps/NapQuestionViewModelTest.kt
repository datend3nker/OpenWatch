package tech.mmarca.openwatch.features.naps

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.EstimatedSleepSession
import tech.mmarca.healthcalculations.insights.EstimatedStage
import tech.mmarca.healthcalculations.insights.EstimatedStageSpan
import tech.mmarca.healthcalculations.insights.WearNap
import tech.mmarca.healthcalculations.insights.WearNaps.NapAnswer
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason
import tech.mmarca.openwatch.devices.core.naps.NapCandidate
import tech.mmarca.openwatch.devices.core.naps.NapCandidateStore

class NapQuestionViewModelTest {
    private val t0 = Instant.parse("2030-01-10T12:00:00Z")
    private val now = t0.plusSeconds(4 * 3600)

    private fun candidate(id: Int, fromMin: Long, minutes: Long = 40, yes: Boolean = false, auto: Boolean = false): NapCandidate {
        val from = t0.plusSeconds(fromMin * 60)
        val to = from.plusSeconds(minutes * 60)
        val session = EstimatedSleepSession(from, to, false, listOf(EstimatedStageSpan(from, to, EstimatedStage.LIGHT)), minutes.toInt(), 0, 0, 0.6f, 0.6f)
        val answers = if (yes) listOf(NapAnswer(from, to, true)) else emptyList()
        return NapCandidate(id, "w", NapReason(WearNap(session), 70f, 8f, true, 58f, 0.9f, 1f, 2, 0.6f, listOf(0.1f, 0.2f, 0.3f), 0.9f, 9f, 2f, answers), 0, auto)
    }

    @Test fun `the oldest open question is the one shown, the next after it is answered`() {
        val a = candidate(1, 0)
        val b = candidate(2, 100)
        assertEquals(1, NapQuestionViewModel.stateOf(listOf(b, a), now).question?.id)
        assertEquals(2, NapQuestionViewModel.stateOf(listOf(b, candidate(1, 0, yes = true)), now).question?.id)
    }

    @Test fun `nothing is shown when nothing is open, and an expired question is gone`() {
        assertNull(NapQuestionViewModel.stateOf(emptyList(), now).question)
        val late = t0.plus(NapCandidateStore.EXPIRY).plusSeconds(3600 * 5)
        assertNull(NapQuestionViewModel.stateOf(listOf(candidate(1, 0)), late).question)
    }

    @Test fun `a clear nap taken without asking is shown with undo for a day`() {
        val auto = candidate(3, 0, yes = true, auto = true)
        assertEquals(listOf(3), NapQuestionViewModel.stateOf(listOf(auto), now).taken.map { it.id })
        assertTrue(NapQuestionViewModel.stateOf(listOf(auto), now.plus(NapQuestionViewModel.UNDO_WINDOW).plusSeconds(3600)).taken.isEmpty())
        assertTrue(NapQuestionViewModel.stateOf(listOf(candidate(4, 0, yes = true)), now).taken.isEmpty())
    }
}
