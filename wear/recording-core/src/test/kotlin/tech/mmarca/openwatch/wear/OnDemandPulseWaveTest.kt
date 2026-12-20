package tech.mmarca.openwatch.wear

import kotlin.math.sin
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDemandPulseWaveTest {

    private fun times(seconds: Int, hz: Int = 20) = LongArray(seconds * hz) { 1_000_000L + it * 1000L / hz }

    @Test
    fun `a resting arm is not moving`() {
        val t = times(20)
        val m = DoubleArray(t.size) { 9.81 + 0.01 * sin(it * 0.7) }
        assertFalse(OnDemandPulseWave.movingNow(t, m))
    }

    @Test
    fun `a waving arm is moving`() {
        val t = times(20)
        val m = DoubleArray(t.size) { 9.81 + 2.0 * sin(it * 0.5) }
        assertTrue(OnDemandPulseWave.movingNow(t, m))
    }

    @Test
    fun `only the last block counts`() {
        val t = times(30)
        val m = DoubleArray(t.size) { if (it < 20 * 10) 9.81 + 2.0 * sin(it * 0.5) else 9.81 }
        assertFalse(OnDemandPulseWave.movingNow(t, m))
    }

    @Test
    fun `too few readings or none say nothing`() {
        assertFalse(OnDemandPulseWave.movingNow(LongArray(0), DoubleArray(0)))
        assertFalse(OnDemandPulseWave.movingNow(longArrayOf(1, 2, 3), doubleArrayOf(0.0, 50.0, 0.0)))
    }

    @Test
    fun `the window is a minute and the wait for rest is shorter than the window`() {
        assertTrue(OnDemandPulseWave.WINDOW_MILLIS == 60_000L)
        assertTrue(OnDemandPulseWave.REST_WAIT_MILLIS < OnDemandPulseWave.WINDOW_MILLIS)
    }
}
