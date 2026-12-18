package tech.mmarca.openwatch.wear

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PulseWaveScheduleTest {

    private val zone = ZoneId.of("Europe/Vienna")

    private fun at(hour: Int, minute: Int = 0): Long = ZonedDateTime.of(2026, 12, 1, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun `a window starts in the day and not at night`() {
        assertTrue(PulseWaveSchedule.mayStart(at(8), zone, null, 0))
        assertTrue(PulseWaveSchedule.mayStart(at(20, 59), zone, null, 0))
        assertFalse(PulseWaveSchedule.mayStart(at(7, 59), zone, null, 0))
        assertFalse(PulseWaveSchedule.mayStart(at(21), zone, null, 0))
        assertFalse(PulseWaveSchedule.mayStart(at(3), zone, null, 0))
    }

    @Test
    fun `two starts are a quarter of an hour apart`() {
        assertFalse(PulseWaveSchedule.mayStart(at(10, 14), zone, at(10), 1))
        assertTrue(PulseWaveSchedule.mayStart(at(10, 15), zone, at(10), 1))
    }

    @Test
    fun `the cap holds`() {
        assertTrue(PulseWaveSchedule.mayStart(at(12), zone, null, PulseWaveSchedule.MAX_WINDOWS_PER_DAY - 1))
        assertFalse(PulseWaveSchedule.mayStart(at(12), zone, null, PulseWaveSchedule.MAX_WINDOWS_PER_DAY))
    }

    @Test
    fun `the day starts at local midnight`() {
        assertEquals(at(0), PulseWaveSchedule.dayStartMillis(at(17, 30), zone))
    }

    @Test
    fun `the motion level is the median spread of the blocks`() {
        val still = DoubleArray(500) { 9.81 + if (it % 2 == 0) 0.02 else -0.02 }
        val times = LongArray(500) { it * 100L }
        assertEquals(0.02, PulseWaveSchedule.motionLevel(times, still)!!, 0.005)
        assertFalse(Stillness.moved(times, still))
        val shaken = DoubleArray(500) { 9.81 + if (it % 2 == 0) 2.0 else -2.0 }
        assertTrue(PulseWaveSchedule.motionLevel(times, shaken)!! > 1.0)
        assertTrue(Stillness.moved(times, shaken))
    }

    @Test
    fun `with too few readings there is no motion level`() {
        assertNull(PulseWaveSchedule.motionLevel(LongArray(0), DoubleArray(0)))
        assertNull(PulseWaveSchedule.motionLevel(longArrayOf(0, 100), doubleArrayOf(9.8, 9.8)))
        assertNotNull(PulseWaveSchedule.motionLevel(LongArray(50) { it * 100L }, DoubleArray(50) { 9.8 }))
    }
}
