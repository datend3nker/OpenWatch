package tech.mmarca.openwatch.wear

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DaytimeHrvScheduleTest {

    private val zone = ZoneId.of("Europe/Vienna")

    private fun at(hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(2026, 11, 3, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun `an attempt starts only in the daytime hours`() {
        assertFalse(DaytimeHrvSchedule.mayStart(at(7, 59), 0, 0, zone))
        assertTrue(DaytimeHrvSchedule.mayStart(at(8), 0, 0, zone))
        assertTrue(DaytimeHrvSchedule.mayStart(at(20, 59), 0, 0, zone))
        assertFalse(DaytimeHrvSchedule.mayStart(at(21), 0, 0, zone))
        assertFalse(DaytimeHrvSchedule.mayStart(at(3), 0, 0, zone))
    }

    @Test
    fun `an attempt waits for the gap and for the budget`() {
        assertFalse(DaytimeHrvSchedule.mayStart(at(12), at(12, 1), 0, zone))
        assertTrue(DaytimeHrvSchedule.mayStart(at(12, 1), at(12, 1), 0, zone))
        assertTrue(DaytimeHrvSchedule.mayStart(at(12), 0, DaytimeHrvSchedule.MAX_WINDOWS_PER_DAY - 1, zone))
        assertFalse(DaytimeHrvSchedule.mayStart(at(12), 0, DaytimeHrvSchedule.MAX_WINDOWS_PER_DAY, zone))
    }

    @Test
    fun `the next start depends on what the attempt spent`() {
        val t = at(10)
        assertEquals(t + 12 * 60_000L, DaytimeHrvSchedule.nextStartAfter(t, DaytimeHrvSchedule.Outcome.STORED))
        assertTrue(
            DaytimeHrvSchedule.nextStartAfter(t, DaytimeHrvSchedule.Outcome.NOT_STILL) <
                DaytimeHrvSchedule.nextStartAfter(t, DaytimeHrvSchedule.Outcome.SPOILED),
        )
        assertTrue(
            DaytimeHrvSchedule.nextStartAfter(t, DaytimeHrvSchedule.Outcome.SPOILED) <
                DaytimeHrvSchedule.nextStartAfter(t, DaytimeHrvSchedule.Outcome.STORED),
        )
    }

    @Test
    fun `the budget counts from the start of the local day`() {
        assertEquals(at(0), DaytimeHrvSchedule.startOfDay(at(15, 30), zone))
    }

    @Test
    fun `a window is kept only when still, on the wrist and with enough beats`() {
        assertTrue(DaytimeHrvSchedule.keep(moved = false, offBodyAtEnd = false, beats = 90, minBeats = 60))
        assertFalse(DaytimeHrvSchedule.keep(moved = true, offBodyAtEnd = false, beats = 90, minBeats = 60))
        assertFalse(DaytimeHrvSchedule.keep(moved = false, offBodyAtEnd = true, beats = 90, minBeats = 60))
        assertFalse(DaytimeHrvSchedule.keep(moved = false, offBodyAtEnd = false, beats = 59, minBeats = 60))
    }

    @Test
    fun `the daily budget keeps the light under an hour`() {
        assertTrue(DaytimeHrvSchedule.MAX_WINDOWS_PER_DAY * DaytimeHrvSchedule.WINDOW_MILLIS <= 60 * 60_000L)
    }
}
