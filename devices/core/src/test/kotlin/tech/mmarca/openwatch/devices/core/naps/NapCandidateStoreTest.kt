package tech.mmarca.openwatch.devices.core.naps

import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.devices.FakeSharedPreferences

class NapCandidateStoreTest {
    private val prefs = FakeSharedPreferences()
    private val seen = ArrayList<Pair<Int, NapState>>()
    private val store = NapCandidateStore(prefs, setOf(NapCandidateObserver { c, s -> seen += c.id to s }))
    private val now = at(300)
    private val W = "watch-a"

    @Test fun `a fresh candidate is open and unconfirmed, written nowhere`() {
        store.update(W, listOf(fresh(0, 60)), now)
        assertEquals(1, store.open(now).size)
        assertTrue(store.confirmed().isEmpty())
        assertEquals(listOf(1 to NapState.UNANSWERED), seen)
    }

    @Test fun `yes confirms exactly the answered span and survives a restart`() {
        store.update(W, listOf(fresh(0, 60), fresh(120, 150)), now)
        val first = store.open(now).first()
        assertTrue(store.answerCandidate(first.id, slept = true, now = now))
        assertEquals(listOf(first.from), store.confirmed().map { it.from })
        assertEquals(1, store.open(now).size)
        val again = NapCandidateStore(prefs)
        assertEquals(listOf(first.from), again.confirmed().map { it.from })
        assertEquals(store.candidates.value, again.candidates.value)
    }

    @Test fun `no removes the candidate and wins over a later re-estimate and an earlier yes`() {
        store.update(W, listOf(fresh(0, 60)), now)
        val c = store.open(now).single()
        store.answerCandidate(c.id, true, now)
        store.answerCandidate(c.id, false, now)
        assertTrue(store.candidates.value.isEmpty())
        // The same nap found again, its onset moved a little: still gone.
        store.update(W, listOf(fresh(2, 62)), now)
        assertTrue(store.candidates.value.isEmpty())
        assertEquals(NapState.NO, seen.last().second)
    }

    @Test fun `an answer from the watch by interval settles the same candidate as the card`() {
        store.update(W, listOf(fresh(0, 60)), now)
        val settled = store.answer(W, at(0), at(60), slept = true, now = now)
        assertEquals(1, settled.size)
        assertFalse(store.answerCandidate(99, true, now))
        assertEquals(1, store.confirmed().size)
    }

    @Test fun `a re-estimate widened past the answer stays unconfirmed`() {
        store.update(W, listOf(fresh(0, 40)), now)
        store.answer(W, at(0), at(40), true, now)
        store.update(W, listOf(fresh(0, 90)), now)
        assertTrue(store.confirmed().isEmpty())
        assertEquals(1, store.open(now).size)
    }

    @Test fun `an unanswered candidate expires after three days and is never offered again`() {
        store.update(W, listOf(fresh(0, 60)), now)
        val later = at(60).plus(NapCandidateStore.EXPIRY).plusSeconds(60)
        assertTrue(store.open(later).isEmpty())
        store.update(W, listOf(fresh(0, 60)), later)
        assertTrue(store.candidates.value.isEmpty())
        assertEquals(NapState.UNANSWERED, seen.first().second)
    }

    @Test fun `the expiry is reported once for a kept candidate`() {
        store.update(W, listOf(fresh(0, 60)), now)
        store.update(W, emptyList(), at(60).plus(NapCandidateStore.EXPIRY).plusSeconds(60))
        assertEquals(listOf(NapState.UNANSWERED, NapState.EXPIRED), seen.map { it.second })
    }

    @Test fun `ids stay with a candidate over a re-estimate`() {
        store.update(W, listOf(fresh(0, 60)), now)
        val id = store.open(now).single().id
        store.update(W, listOf(fresh(1, 62)), now)
        assertEquals(id, store.open(now).single().id)
    }

    @Test fun `the auto skip answers yes and marks the candidate`() {
        store.update(W, listOf(fresh(0, 60)), now) { true }
        val c = store.confirmed().single()
        assertTrue(c.auto)
        assertEquals(NapState.AUTO, seen.last().second)
        assertTrue(store.open(now).isEmpty())
        // Undo: a later no removes it.
        store.answerCandidate(c.id, false, now)
        assertTrue(store.candidates.value.isEmpty())
        assertEquals(NapState.NO, seen.last().second)
    }

    @Test fun `the auto skip does not take a candidate that was answered before`() {
        store.update(W, listOf(fresh(0, 60)), now)
        store.answer(W, at(0), at(60), false, now)
        store.update(W, listOf(fresh(0, 60)), now) { true }
        assertTrue(store.candidates.value.isEmpty())
    }

    @Test fun `candidates are bounded and written onsets are pruned`() {
        store.update(W, (0 until NapCandidateStore.MAX_CANDIDATES + 10).map { fresh(it * 100L, it * 100L + 30) }, at(100_000 * 0 + 6_000))
        assertTrue(store.candidates.value.size <= NapCandidateStore.MAX_CANDIDATES)
        store.setWritten(W, setOf(now.minus(Duration.ofDays(30)).toEpochMilli(), now.toEpochMilli()), now)
        assertEquals(setOf(now.toEpochMilli()), store.writtenOnsets(W))
        assertEquals(setOf(now.toEpochMilli()), NapCandidateStore(prefs).writtenOnsets(W))
    }

    @Test fun `a corrupt line is dropped and the rest read`() {
        store.update(W, listOf(fresh(0, 60)), now)
        prefs.edit().putString("candidates", "garbage|1\n" + prefs.getString("candidates", "")).apply()
        assertEquals(1, NapCandidateStore(prefs).candidates.value.size)
    }

    @Test fun `the codec round trips a candidate with every field`() {
        val r = reason(0, 50, yes = listOf(tech.mmarca.healthcalculations.insights.WearNaps.NapAnswer(at(0), at(50), true)))
        val c = NapCandidate(7, "w", r, -3600, auto = true)
        assertEquals(c, NapCandidateCodec.parse(NapCandidateCodec.format(c)))
        assertNull(NapCandidateCodec.parse("1|2"))
        assertNotNull(NapCandidateCodec.parseAnswer(NapCandidateCodec.formatAnswer(DeviceAnswer("w", tech.mmarca.healthcalculations.insights.WearNaps.NapAnswer(at(0), at(5), false)))))
    }

    @Test fun `an observer that throws does not break the store`() {
        val s = NapCandidateStore(FakeSharedPreferences(), setOf(NapCandidateObserver { _, _ -> error("boom") }))
        s.update(W, listOf(fresh(0, 60)), now)
        assertEquals(1, s.open(now).size)
    }

    @Test fun `a confirmed nap does not expire with the three days, and its aging out leaves its session recorded as forgotten`() {
        store.update(W, listOf(fresh(0, 60)), now)
        store.answer(W, at(0), at(60), true, now)
        store.setWritten(W, setOf(at(0).toEpochMilli()), now)
        val later = at(60).plus(NapCandidateStore.EXPIRY).plusSeconds(60)
        store.update(W, emptyList(), later)
        assertEquals(1, store.confirmed(W).size)
        assertEquals(setOf(at(0).toEpochMilli()), store.writtenOnsets(W))
        // Past its keep it is forgotten, with the record that a session was written: nothing deletes that session.
        val old = at(60).plus(NapCandidateStore.CONFIRMED_KEEP).plusSeconds(60)
        store.update(W, listOf(fresh(0, 60)), old)
        assertTrue(store.confirmed(W).isEmpty())
        assertTrue(store.writtenOnsets(W).isEmpty())
    }

    @Test fun `one watch's candidates, answers and written sessions are not another's`() {
        store.update("watch-a", listOf(fresh(0, 60)), now)
        store.update("watch-b", listOf(fresh(0, 60)), now)
        assertEquals(2, store.candidates.value.size)
        store.answer("watch-a", at(0), at(60), true, now)
        assertEquals(1, store.confirmed("watch-a").size)
        assertTrue(store.confirmed("watch-b").isEmpty())
        assertEquals(1, store.open(now, "watch-b").size)
        // B's estimate no longer finding its nap drops B's only.
        store.update("watch-b", emptyList(), now)
        assertEquals(1, store.confirmed("watch-a").size)
        store.setWritten("watch-a", setOf(at(0).toEpochMilli()), now)
        assertTrue(store.writtenOnsets("watch-b").isEmpty())
        // A no for B does not touch A's yes.
        store.update("watch-b", listOf(fresh(0, 60)), now)
        store.answer("watch-b", at(0), at(60), false, now)
        assertEquals(1, store.confirmed("watch-a").size)
    }
}
