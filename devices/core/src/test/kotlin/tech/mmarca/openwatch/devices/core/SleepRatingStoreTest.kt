package tech.mmarca.openwatch.devices.core

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.devices.FakeSharedPreferences

class SleepRatingStoreTest {
    private val prefs = FakeSharedPreferences()

    @Test fun `ratings are kept oldest first, survive a restart and a repeat replaces`() {
        val s = SleepRatingStore(prefs)
        s.add(SleepRating(2_000L, 4, "w"))
        s.add(SleepRating(1_000L, 2, null))
        s.add(SleepRating(2_000L, 5, "w"))
        val expected = listOf(SleepRating(1_000L, 2, null), SleepRating(2_000L, 5, "w"))
        assertEquals(expected, s.ratings.value)
        assertEquals(expected, SleepRatingStore(prefs).ratings.value)
    }

    @Test fun `a rating outside 1 to 5 is dropped and the oldest go past the bound`() {
        val s = SleepRatingStore(prefs)
        s.add(SleepRating(1L, 0, "w"))
        s.add(SleepRating(1L, 6, "w"))
        assertEquals(emptyList<SleepRating>(), s.ratings.value)
        repeat(SleepRatingStore.MAX_RATINGS + 3) { s.add(SleepRating(it + 1L, 3, "w")) }
        assertEquals(SleepRatingStore.MAX_RATINGS, s.ratings.value.size)
        assertEquals(4L, s.ratings.value.first().atMillis)
    }
}
