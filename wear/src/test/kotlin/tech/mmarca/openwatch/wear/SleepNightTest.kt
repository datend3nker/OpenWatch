package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.wearlink.DaySummary

class SleepNightTest {

    @Test
    fun `a night with stages gives bed, asleep, awake, times and the deep and REM share`() {
        val night = SleepNight.of(
            DaySummary(
                1, sleepMinutes = 420, awakeMinutes = 30, remMinutes = 90, lightMinutes = 240, deepMinutes = 90,
                restingBpm = 52, bedMinutes = 450, bedStartMinute = 23 * 60 + 10, bedEndMinute = 6 * 60 + 40,
            ),
        )!!
        assertEquals(450, night.inBedMinutes)
        assertEquals(420, night.asleepMinutes)
        assertEquals(30, night.awakeMinutes)
        assertEquals(23 * 60 + 10, night.bedtimeMinute)
        assertEquals(6 * 60 + 40, night.wakeMinute)
        assertEquals(43, night.deepRemPercent)
        assertEquals(52, night.restingBpm)
    }

    @Test
    fun `a night without stages or from an older phone leaves out what it lacks`() {
        val night = SleepNight.of(DaySummary(1, sleepMinutes = 400))!!
        assertEquals(400, night.asleepMinutes)
        assertNull(night.inBedMinutes)
        assertNull(night.deepRemPercent)
        assertNull(night.bedtimeMinute)
    }

    @Test
    fun `a day without a night is none`() {
        assertNull(SleepNight.of(DaySummary(1, restingBpm = 50)))
        assertNull(SleepNight.of(null))
    }
}
