package tech.mmarca.openwatch.wear

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.wear.NapQuestion.Open

class NapQuestionTest {
    private val zone = ZoneId.of("UTC")
    private val noon = ZonedDateTime.of(2030, 1, 10, 15, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun napEndedAgo(minutes: Long, length: Long = 40) = Open(noon - (minutes + length) * 60_000, noon - minutes * 60_000)

    private fun due(
        open: List<Open>,
        enabled: Boolean = true,
        now: Long = noon,
        answered: Set<Open> = emptySet(),
        sleepHeld: Boolean = false,
        workout: Boolean = false,
        rating: Boolean = false,
        asked: Long? = null,
    ) = NapQuestion.due(enabled, now, open, answered, sleepHeld, workout, rating, asked, zone)

    @Test fun `an open question is asked, oldest first, at most two`() {
        val a = napEndedAgo(600)
        val b = napEndedAgo(300)
        val c = napEndedAgo(120)
        assertEquals(listOf(a, b), due(listOf(c, b, a)))
    }

    @Test fun `nothing when off, asleep, in a workout or when the rating waits`() {
        val q = listOf(napEndedAgo(120))
        assertEquals(emptyList<Open>(), due(q, enabled = false))
        assertEquals(emptyList<Open>(), due(q, sleepHeld = true))
        assertEquals(emptyList<Open>(), due(q, workout = true))
        assertEquals(emptyList<Open>(), due(q, rating = true))
    }

    @Test fun `never at night`() {
        val q = listOf(napEndedAgo(120))
        for (hour in listOf(22, 23, 0, 3, 6)) {
            val at = ZonedDateTime.of(2030, 1, 10, hour, 30, 0, 0, zone).toInstant().toEpochMilli()
            assertEquals("hour $hour", emptyList<Open>(), due(listOf(Open(at - 3_000_000, at - 1_200_000)), now = at))
        }
        val morning = ZonedDateTime.of(2030, 1, 10, 7, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(1, due(listOf(Open(morning - 3_000_000, morning - 1_200_000)), now = morning).size)
        assertEquals(1, due(q).size)
    }

    @Test fun `a prompt waits three hours after the last ask, whatever came of it`() {
        val q = listOf(napEndedAgo(300))
        assertEquals(emptyList<Open>(), due(q, asked = noon - 179 * 60_000))
        assertEquals(1, due(q, asked = noon - 180 * 60_000).size)
    }

    @Test fun `a no for one leaves the other asked, an answered one is not asked again`() {
        val a = napEndedAgo(600)
        val b = napEndedAgo(300)
        assertEquals(listOf(b), due(listOf(a, b), answered = setOf(a)))
    }

    @Test fun `a nap that has just ended or is too old is not asked`() {
        assertEquals(emptyList<Open>(), due(listOf(napEndedAgo(5))))
        assertEquals(1, due(listOf(napEndedAgo(10))).size)
        assertEquals(emptyList<Open>(), due(listOf(napEndedAgo(3 * 24 * 60 + 1))))
        assertEquals(emptyList<Open>(), due(listOf(Open(noon, noon))))
    }
}
