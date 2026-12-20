package tech.mmarca.openwatch.wear

import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WokeQuestionTest {
    private val zone = ZoneOffset.UTC
    private fun at(hour: Int, minute: Int = 0, day: Int = 14) = LocalDateTime.of(2026, 12, day, hour, minute).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val night = SleepRatingPrompt.Night(at(23, 0, 13), at(7, 0))

    private fun due(
        now: Long = at(7, 30),
        night: SleepRatingPrompt.Night? = this.night,
        enabled: Boolean = true,
        held: Boolean = false,
        workout: Boolean = false,
        rating: Boolean = false,
        answered: Set<Long> = emptySet(),
        asked: Long? = null,
    ) = WokeQuestion.due(enabled, now, night, held, workout, rating, answered, asked, zone)

    @Test fun `asked once the wearer has been up a while after a real night`() {
        assertTrue(due())
        assertFalse(due(now = at(7, 10)))
        assertTrue(due(now = at(7, 15)))
    }

    @Test fun `not while asleep, in a workout, with the rating waiting or the setting off`() {
        assertFalse(due(held = true))
        assertFalse(due(workout = true))
        assertFalse(due(rating = true))
        assertFalse(due(enabled = false))
        assertFalse(due(night = null))
    }

    @Test fun `not at night and not for a nap or a wake-up long gone`() {
        val early = SleepRatingPrompt.Night(at(20, 0, 13), at(4, 0))
        assertFalse(due(now = at(4, 30), night = early))
        assertFalse(due(now = at(6, 59)))
        assertFalse(due(now = at(7, 0, 15)))
        val late = SleepRatingPrompt.Night(at(10, 0), at(15, 0))
        assertFalse(due(now = at(22, 30), night = late))
        assertTrue(due(now = at(21, 59), night = late))
        assertFalse(due(night = SleepRatingPrompt.Night(at(5, 0), at(7, 0))))
    }

    @Test fun `answered on either device or asked already means not again, the next day is a new question`() {
        val day = WokeQuestion.dayOf(night.wokeMillis, zone)
        assertFalse(due(answered = setOf(day)))
        assertFalse(due(asked = day))
        assertTrue(due(answered = setOf(day - 1), asked = day - 1))
        assertEquals(day + 1, WokeQuestion.dayOf(at(1, 0, 15), zone))
    }
}
