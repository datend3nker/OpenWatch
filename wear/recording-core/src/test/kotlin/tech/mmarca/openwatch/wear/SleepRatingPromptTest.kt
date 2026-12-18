package tech.mmarca.openwatch.wear

import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepRatingPromptTest {

    private val zone = ZoneOffset.UTC

    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute).toEpochSecond(zone) * 1000

    /** Slept 23:00 to 06:30, woke 06:30. */
    private val night = SleepRatingPrompt.Night(at(7, 23), at(8, 6, 30))

    private fun due(
        now: Long = at(8, 7),
        night: SleepRatingPrompt.Night? = this.night,
        enabled: Boolean = true,
        held: Boolean = false,
        rated: Long? = null,
        asked: Long? = null,
    ) = SleepRatingPrompt.due(enabled, now, night, held, rated, asked, zone)

    @Test
    fun `a morning after a night, unrated and unasked, is due`() {
        assertTrue(due())
    }

    @Test
    fun `it waits ten minutes after the wake and is due once they have passed`() {
        assertFalse(due(now = at(8, 6, 35)))
        assertTrue(due(now = at(8, 6, 40)))
    }

    @Test
    fun `it is not due three hours after the wake`() {
        assertTrue(due(now = at(8, 9, 30)))
        assertFalse(due(now = at(8, 9, 31)))
    }

    @Test
    fun `it is never due outside the morning window`() {
        // Woke at 04:00, so the age fits, but it is night.
        val early = SleepRatingPrompt.Night(at(7, 21), at(8, 4))
        assertFalse(due(now = at(8, 5, 59), night = early))
        assertTrue(due(now = at(8, 6), night = early))
        // Woke at 10:30 after a late night: due until noon, not after.
        val late = SleepRatingPrompt.Night(at(8, 2), at(8, 10, 30))
        assertTrue(due(now = at(8, 11, 59), night = late))
        assertFalse(due(now = at(8, 12), night = late))
    }

    @Test
    fun `a rating logged today, in the quick log or from the prompt, ends it`() {
        assertFalse(due(rated = at(8, 6, 45)))
        // Rated in the evening before bed, the same local day as the evening, not the morning.
        assertTrue(due(rated = at(7, 22)))
    }

    @Test
    fun `it asks once a morning`() {
        assertFalse(due(asked = at(8, 6, 41)))
        assertTrue(due(asked = at(7, 7)))
    }

    @Test
    fun `a nap is not a night`() {
        assertFalse(due(night = SleepRatingPrompt.Night(at(8, 3, 31), at(8, 6, 30))))
        assertTrue(due(night = SleepRatingPrompt.Night(at(8, 3, 30), at(8, 6, 30))))
    }

    @Test
    fun `it is not due while sleep is held, with the prompt off, or with no night known`() {
        assertFalse(due(held = true))
        assertFalse(due(enabled = false))
        assertFalse(due(night = null))
    }
}
