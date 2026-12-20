package tech.mmarca.openwatch.devices.core.woke

import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.devices.FakeSharedPreferences

class WokeQuestionStoreTest {
    private val zone = ZoneOffset.UTC
    private val hour = 3_600_000L
    private val day0 = 1_800_000_000_000L - 1_800_000_000_000L % (24 * hour)
    private fun wake(d: Int, h: Int = 7) = day0 + d * 24 * hour + h * hour

    @Test fun `a night is asked once the wearer has been up a while, and not before`() {
        val store = WokeQuestionStore(null)
        store.noteWake(wake(1), wake(1) + 5 * 60_000L, zone)
        assertNull(store.open(wake(1) + 5 * 60_000L, zone))
        assertEquals(WokeQuestionStore.dayOf(wake(1), zone), store.open(wake(1) + 20 * 60_000L, zone)?.day)
    }

    @Test fun `nobody is asked at night, a wake-up before dawn is asked when the day begins`() {
        val store = WokeQuestionStore(null)
        store.noteWake(wake(1, 4), wake(1, 5), zone)
        assertNull(store.open(wake(1, 5), zone))
        assertNull(store.open(wake(1, 6) + 59 * 60_000L, zone))
        assertEquals(WokeQuestionStore.dayOf(wake(1, 4), zone), store.open(wake(1, 7), zone)?.day)
        assertNull(store.open(wake(1, 22), zone))
    }

    @Test fun `a night seen twice is one question, and one too old or in the future is none`() {
        val store = WokeQuestionStore(null)
        store.noteWake(wake(1), wake(1) + hour, zone)
        store.noteWake(wake(1) + 60_000L, wake(1) + 2 * hour, zone)
        store.noteWake(wake(-3), wake(1), zone)
        store.noteWake(wake(2), wake(1), zone)
        assertEquals(1, store.entries.value.size)
    }

    @Test fun `a newer wake-up closes the question of the night before, an answered night stays`() {
        val store = WokeQuestionStore(null)
        store.noteWake(wake(1), wake(1) + hour, zone)
        store.noteWake(wake(2), wake(2) + hour, zone)
        assertEquals(listOf(WokeQuestionStore.dayOf(wake(2), zone)), store.entries.value.map { it.day })

        assertTrue(store.answerDay(WokeQuestionStore.dayOf(wake(2), zone), true, wake(2) + 2 * hour, zone))
        store.noteWake(wake(3), wake(3) + hour, zone)
        assertEquals(2, store.entries.value.size)
        assertEquals(listOf(WokeQuestionStore.dayOf(wake(2), zone)), store.answeredDays())
    }

    @Test fun `an answer closes the question and the later answer of the night wins, a stale one is dropped`() {
        val store = WokeQuestionStore(null)
        store.noteWake(wake(1), wake(1) + hour, zone)
        val day = WokeQuestionStore.dayOf(wake(1), zone)
        assertTrue(store.answerDay(day, false, wake(1) + 2 * hour, zone))
        assertNull(store.open(wake(1) + 3 * hour, zone))
        assertFalse(store.answerDay(day, false, wake(1) + 3 * hour, zone))
        assertFalse(store.answer(wake(1), true, false, wake(1) + hour, zone))
        assertTrue(store.answer(wake(1), true, false, wake(1) + 4 * hour, zone))
        assertEquals(WokeAnswer(true, false, wake(1) + 4 * hour), store.entries.value.single().answer)
    }

    @Test fun `the clock's proof never replaces the wearer's answer, the wearer's replaces the proof whenever it came`() {
        val store = WokeQuestionStore(null)
        assertTrue(store.answer(wake(1), natural = false, automatic = true, atMillis = wake(1) + 2 * hour, zone = zone))
        assertTrue(store.answer(wake(1), natural = true, automatic = false, atMillis = wake(1) + hour, zone = zone))
        assertFalse(store.answer(wake(1), natural = false, automatic = true, atMillis = wake(1) + 5 * hour, zone = zone))
        assertEquals(true, store.entries.value.single().answer?.natural)
    }

    @Test fun `an answer from the watch alone keeps the night, before its time is none`() {
        val store = WokeQuestionStore(null)
        assertFalse(store.answer(wake(1), true, false, wake(1) - 1, zone))
        assertTrue(store.answer(wake(1), true, false, wake(1) + hour, zone))
        store.noteWake(wake(1) + 60_000L, wake(1) + 2 * hour, zone)
        assertEquals(1, store.entries.value.size)
        assertNull(store.open(wake(1) + 3 * hour, zone))
    }

    @Test fun `what is kept survives a restart and answers outlive their question`() {
        val prefs = FakeSharedPreferences()
        val store = WokeQuestionStore(prefs)
        store.noteWake(wake(1), wake(1) + hour, zone)
        store.answer(wake(1), true, true, wake(1) + 2 * hour, zone)
        store.noteWake(wake(2), wake(2) + hour, zone)

        val again = WokeQuestionStore(prefs)
        assertEquals(store.entries.value, again.entries.value)
        assertEquals(WokeAnswer(true, true, wake(1) + 2 * hour), again.entries.value.first().answer)
        again.noteWake(wake(80), wake(80) + hour, zone)
        assertEquals(listOf(WokeQuestionStore.dayOf(wake(80), zone)), again.entries.value.map { it.day })
    }

    @Test fun `observers hear each change`() {
        val heard = mutableListOf<Instant>()
        val store = WokeQuestionStore(null, setOf(WokeQuestionObserver { heard += it }))
        store.noteWake(wake(1), wake(1) + hour, zone)
        store.answer(wake(1), true, false, wake(1) + 2 * hour, zone)
        assertEquals(2, heard.size)
    }
}
