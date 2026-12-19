package tech.mmarca.openwatch.devices.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.devices.FakeSharedPreferences

class SkiMinuteStoreTest {
    private val prefs = FakeSharedPreferences()

    @Test fun `only the ski sports publish`() {
        assertTrue(SkiSports.publishes(61))
        assertTrue(SkiSports.publishes(62))
        assertFalse(SkiSports.publishes(56)) // running
        assertFalse(SkiSports.publishes(0))
    }

    @Test fun `minutes are kept oldest first, survive a restart and a repeat changes nothing`() {
        val s = SkiMinuteStore(prefs)
        s.add(mapOf(120_000L to 3.4, 60_000L to 0.0), mapOf(60_000L to 12))
        s.add(mapOf(120_000L to 3.4, 60_000L to 0.0), mapOf(60_000L to 12))
        val expected = listOf(SkiMinute(60_000L, 0.0, 12), SkiMinute(120_000L, 3.4, null))
        assertEquals(expected, s.minutes.value)
        assertEquals(expected, SkiMinuteStore(prefs).minutes.value)
    }

    @Test fun `a later pull merges, and a field it lacks keeps its value`() {
        val s = SkiMinuteStore(prefs)
        s.add(mapOf(60_000L to 5.0), emptyMap())
        s.add(emptyMap(), mapOf(60_000L to 0))
        assertEquals(listOf(SkiMinute(60_000L, 5.0, 0)), s.minutes.value)
    }

    @Test fun `a negative or non-positive value is dropped and the oldest go past the bound`() {
        val s = SkiMinuteStore(prefs)
        s.add(mapOf(0L to 1.0, 60_000L to -1.0), mapOf(120_000L to -3))
        assertEquals(emptyList<SkiMinute>(), s.minutes.value)
        val many = (1..SkiMinuteStore.MAX_MINUTES + 3).associate { it * 60_000L to 1.0 }
        s.add(many, emptyMap())
        assertEquals(SkiMinuteStore.MAX_MINUTES, s.minutes.value.size)
        assertEquals(4 * 60_000L, s.minutes.value.first().startMillis)
    }
}
