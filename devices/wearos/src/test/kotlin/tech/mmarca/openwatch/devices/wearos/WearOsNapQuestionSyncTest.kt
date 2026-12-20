package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.devices.core.naps.FreshNap
import tech.mmarca.openwatch.devices.core.naps.NapCandidateStore
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkNapQuestions

class WearOsNapQuestionSyncTest {
    private val t0 = Instant.parse("2030-01-10T12:00:00Z")
    private val now = t0.plusSeconds(6 * 3600)
    private val store = NapCandidateStore(null)
    private val W = "watch-a"

    @Test fun `the open candidates go to the watch as whole-minute questions, four at most, oldest first`() {
        store.update(W, (0 until 6).map { WearOsNapTestData.fresh(t0.plusSeconds(it * 1800L + 7), 25) }, now)
        val questions = WearOsNapQuestionSync.questions(store, now, W)
        assertEquals(4, questions.size)
        assertEquals(questions.sortedBy { it.fromMinute }, questions)
        assertTrue(questions.all { it.minutes >= 24 })
    }

    @Test fun `an answered or expired candidate is no longer sent`() {
        store.update(W, listOf(WearOsNapTestData.fresh(t0, 30), WearOsNapTestData.fresh(t0.plusSeconds(4000), 30)), now)
        val first = store.open(now, W).first()
        store.answerCandidate(first.id, false, now)
        assertEquals(1, WearOsNapQuestionSync.questions(store, now, W).size)
        assertTrue(WearOsNapQuestionSync.questions(store, now.plus(NapCandidateStore.EXPIRY).plusSeconds(10_000), W).isEmpty())
    }

    @Test fun `an answer entry from the watch settles the candidate in the store through the entry sync`() {
        store.update(W, listOf(WearOsNapTestData.fresh(t0, 40)), now)
        val question = WearOsNapQuestionSync.questions(store, now, W).single()
        val entry = WearLinkNapQuestions.answer(question, true, now.toEpochMilli())!!
        val (q, slept) = WearLinkNapQuestions.answered(entry)!!
        store.answer(W, Instant.ofEpochMilli(q.fromMillis), Instant.ofEpochMilli(q.toMillis), slept, now)
        assertEquals(1, store.confirmed().size)
        assertEquals(WearLinkEntry.Type.NAP_ANSWER, entry.type)
    }
}
