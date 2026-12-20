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

    // Five readings a second, a magnitude each; [shakenFrom] on, the arm moves (synthetic).
    private fun trace(seconds: Int, shakenFrom: Int = Int.MAX_VALUE): Pair<LongArray, DoubleArray> {
        val times = LongArray(seconds * 5) { it * 200L }
        val magnitudes = DoubleArray(seconds * 5) {
            if (it / 5 >= shakenFrom) 9.81 + if (it % 2 == 0) 2.0 else -2.0 else 9.81 + if (it % 2 == 0) 0.02 else -0.02
        }
        return times to magnitudes
    }

    @Test
    fun `the light waits for an arm that has rested for the span`() {
        val (still, stillMagnitudes) = trace(20)
        assertTrue(PulseWaveSchedule.atRest(still, stillMagnitudes))
        // Moving until 8 s ago: not yet 10 s of rest. Moving until 10 s ago: enough.
        val (t1, m1) = trace(20, shakenFrom = 0).let { (t, m) -> t to DoubleArray(m.size) { i -> if (i < 5 * 11) m[i] else 9.81 + if (i % 2 == 0) 0.02 else -0.02 } }
        assertFalse(PulseWaveSchedule.atRest(t1, m1))
        val (t2, m2) = trace(25, shakenFrom = 0).let { (t, m) -> t to DoubleArray(m.size) { i -> if (i < 5 * 10) m[i] else 9.81 + if (i % 2 == 0) 0.02 else -0.02 } }
        assertTrue(PulseWaveSchedule.atRest(t2, m2))
    }

    @Test
    fun `an arm that moves now is not at rest, nor is a short or empty trace`() {
        val (times, magnitudes) = trace(20, shakenFrom = 15)
        assertFalse(PulseWaveSchedule.atRest(times, magnitudes))
        val (short, shortMagnitudes) = trace(4)
        assertFalse(PulseWaveSchedule.atRest(short, shortMagnitudes))
        assertFalse(PulseWaveSchedule.atRest(LongArray(0), DoubleArray(0)))
    }

    @Test
    fun `a wait gives up soon and asks again before a whole interval`() {
        assertTrue(PulseWaveSchedule.WAIT_MILLIS < PulseWaveSchedule.RETRY_MILLIS)
        assertTrue(PulseWaveSchedule.RETRY_MILLIS < PulseWaveSchedule.INTERVAL_MILLIS)
    }
}
