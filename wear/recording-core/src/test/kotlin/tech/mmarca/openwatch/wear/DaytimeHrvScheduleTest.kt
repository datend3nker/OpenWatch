package tech.mmarca.openwatch.wear

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.signal.HrvRmssd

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
    fun `the daily budget keeps the light under fifty minutes`() {
        assertTrue(DaytimeHrvSchedule.MAX_WINDOWS_PER_DAY * DaytimeHrvSchedule.WINDOW_MILLIS <= 50 * 60_000L)
    }

    @Test
    fun `a two minute window with its beats is the shape of the schedule`() {
        assertEquals(120_000L, DaytimeHrvSchedule.WINDOW_MILLIS)
        assertEquals(15_000L, DaytimeHrvSchedule.PROBE_MILLIS)
        // A still moment is looked for again within two minutes, and a spoiled window waits less than before.
        assertTrue(DaytimeHrvSchedule.RETRY_GAP_MILLIS <= 90_000L)
        assertTrue(DaytimeHrvSchedule.SPOILED_GAP_MILLIS > DaytimeHrvSchedule.RETRY_GAP_MILLIS)
        assertEquals(t0 + 75_000L, DaytimeHrvSchedule.nextStartAfter(t0, DaytimeHrvSchedule.Outcome.NOT_STILL))
    }

    private val t0 = 1_000_000L

    @Test
    fun `probes are bounded to the attempt cap in any hour`() {
        val now = at(12)
        val full = List(DaytimeHrvSchedule.MAX_ATTEMPTS_PER_HOUR) { now - 59 * 60_000L + it * 1_000L }
        assertFalse(DaytimeHrvSchedule.mayStart(now, 0, 0, zone, full))
        // The oldest attempt leaves the hour, so one more may start.
        assertTrue(DaytimeHrvSchedule.mayStart(now + 2 * 60_000L, 0, 0, zone, full))
        assertTrue(DaytimeHrvSchedule.mayStart(now, 0, 0, zone, full.drop(1)))
        // The wake lock the cap allows is under what a probe every four minutes held before (15 x 30 s).
        assertTrue(DaytimeHrvSchedule.MAX_ATTEMPTS_PER_HOUR * DaytimeHrvSchedule.PROBE_MILLIS <= 15 * 30_000L)
    }

    @Test
    fun `a minute of a resting pulse reaches the beat minimum, a poor one does not`() {
        // 65 bpm, successive differences of 40 ms: 64 intervals in 60 s.
        val resting = beatTimes(List(64) { if (it % 2 == 0) 900.0 else 940.0 })
        val result = HrvRmssd.of(resting.toDoubleArray(), DaytimeHrvSchedule.MIN_CLEAN_BEATS)
        assertTrue(result != null && result.beatCount >= DaytimeHrvSchedule.MIN_CLEAN_BEATS)
        // The spot HRV's floor of 60 would also keep it only barely; the daytime floor is below it.
        assertTrue(DaytimeHrvSchedule.MIN_CLEAN_BEATS < SpotRules.HRV_MIN_CLEAN_BEATS)
        // Half the minute lost to a moving finger: 30 beats are no window.
        val poor = beatTimes(List(30) { if (it % 2 == 0) 900.0 else 940.0 })
        assertNull(HrvRmssd.of(poor.toDoubleArray(), DaytimeHrvSchedule.MIN_CLEAN_BEATS))
        assertFalse(DaytimeHrvSchedule.keep(moved = false, offBodyAtEnd = false, beats = 39, minBeats = DaytimeHrvSchedule.MIN_CLEAN_BEATS))
        assertTrue(DaytimeHrvSchedule.keep(moved = false, offBodyAtEnd = false, beats = 40, minBeats = DaytimeHrvSchedule.MIN_CLEAN_BEATS))
    }

    private fun beatTimes(intervals: List<Double>): List<Double> =
        intervals.runningFold(0.0) { at, step -> at + step }
}
