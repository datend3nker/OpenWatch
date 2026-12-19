package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSamples
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

class WearMetricsTest {

    @Test
    fun `every metric reads back what it wrote, at the value's own time`() {
        val sample = WearLinkProtocol.HeartRateSample(1_791_616_222_062, 83)
        assertEquals(sample, roundTrip(WearMetrics.HEART_RATE, sample))
        assertEquals(sample.epochMillis, WearMetrics.HEART_RATE.timeOf(sample))

        val minute = WearLinkProtocol.SleepMinute(
            epochMillis = 1_791_568_860_000,
            kind = WearLinkProtocol.MinuteKind.RAW,
            offsetSeconds = 7200,
            flags = 48,
            sampleCount = 374,
            movement10 = 0,
            bpm = 64,
            heartRateSd10 = 12,
            heartRateSamples = 6,
            meanMilliG = intArrayOf(-137, -754, 637),
            sdMilliG = intArrayOf(3, 3, 3),
            zAngleMin = 40,
            zAngleMax = 41,
            zAngleDelta10 = null,
        )
        val back = roundTrip(WearMetrics.SLEEP_MINUTES, minute)
        // SleepMinute holds arrays, so compare the lines rather than the objects.
        assertEquals(WearLinkProtocol.formatSleepMinute(minute), back?.let(WearLinkProtocol::formatSleepMinute))
        assertEquals(minute.epochMillis, WearMetrics.SLEEP_MINUTES.timeOf(minute))

        val steps = WearLinkProtocol.StepMinute(1_791_568_860_000, 74)
        assertEquals(steps, roundTrip(WearMetrics.STEPS, steps))
        assertEquals(steps.epochMillis, WearMetrics.STEPS.timeOf(steps))

        val floors = WearLinkProtocol.AscentMinute(1_791_568_860_000, 2)
        assertEquals(floors, roundTrip(WearMetrics.ASCENT, floors))
        assertEquals(floors.epochMillis, WearMetrics.ASCENT.timeOf(floors))

        val hrv = WearLinkProtocol.HrvWindow(1_791_568_860_000, 452, 280)
        assertEquals(hrv, roundTrip(WearMetrics.HRV, hrv))
        assertEquals(hrv.epochMillis, WearMetrics.HRV.timeOf(hrv))

        val entry = WearLinkEntry.of(1_791_616_222_062, WearLinkEntry.Type.BLOOD_PRESSURE, 121.0, 79.0)
        assertEquals(entry, roundTrip(WearMetrics.ENTRIES, entry))
        assertEquals(entry.epochMillis, WearMetrics.ENTRIES.timeOf(entry))
    }

    @Test
    fun `an entry is final once made, and kept a month like a workout`() {
        assertEquals(WearMetric.OnSameTime.KEEP, WearMetrics.ENTRIES.onSameTime)
        assertEquals(WearMetric.MONTH_MILLIS, WearMetrics.ENTRIES.retentionMillis)
        assertEquals(WearMetrics.WORKOUTS.retentionMillis, WearMetrics.ENTRIES.retentionMillis)
        // The link serves it to `SINCE` by its key, as every one-line series.
        assertTrue(WearMetrics.ENTRIES in WearMetrics.SERIES)
    }

    @Test
    fun `the pulse-wave log is kept four weeks and served by key`() {
        assertEquals(28L * 24 * 60 * 60 * 1000, WearMetrics.PULSE_WAVE.retentionMillis)
        assertTrue(WearMetrics.PULSE_WAVE in WearMetrics.SERIES)
        val window = tech.mmarca.openwatch.wearlink.WearLinkPulseWave(1_700_000_000_000, 24, 26, 80, 800, 1_900, null, -500, null, 30)
        assertEquals(window, roundTrip(WearMetrics.PULSE_WAVE, window))
    }

    @Test
    fun `a row another build wrote and this one cannot read decodes to nothing`() {
        assertNull(WearMetrics.HEART_RATE.decode("HR not-a-time 83"))
        assertNull(WearMetrics.SLEEP_MINUTES.decode("XX 1 2 3"))
    }

    @Test
    fun `keys are unique and are the capabilities the link announces`() {
        val keys = WearMetrics.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(
            listOf(WearLinkProtocol.CAP_HEART_RATE, WearLinkProtocol.CAP_SLEEP_MINUTES, WearLinkProtocol.CAP_STEPS, WearLinkProtocol.CAP_ASCENT, WearLinkProtocol.CAP_HRV,
                WearLinkProtocol.CAP_RESPIRATORY_RATE, WearLinkProtocol.CAP_SKIN_TEMPERATURE, WearLinkProtocol.CAP_SPO2,
                WearLinkProtocol.CAP_ENTRIES, WearLinkProtocol.CAP_RUN_DYNAMICS, WearLinkProtocol.CAP_PULSE_WAVE, WearLinkProtocol.CAP_ECG_TRACE, WearLinkProtocol.CAP_ECG, WearLinkAlarmSamples.CAP,
                WearLinkProtocol.CAP_WORKOUTS, "wp", "wr", "wl",
            ),
            keys,
        )
    }

    @Test
    fun `a sample is final once taken, a minute is rewritten as it fills in`() {
        assertEquals(WearMetric.OnSameTime.KEEP, WearMetrics.HEART_RATE.onSameTime)
        assertEquals(WearMetric.OnSameTime.REPLACE, WearMetrics.SLEEP_MINUTES.onSameTime)
        assertEquals(WearMetric.OnSameTime.REPLACE, WearMetrics.STEPS.onSameTime)
        assertEquals(WearMetric.OnSameTime.REPLACE, WearMetrics.ASCENT.onSameTime)
        assertEquals(WearMetric.OnSameTime.KEEP, WearMetrics.HRV.onSameTime)
    }

    private fun <T> roundTrip(metric: WearMetric<T>, value: T): T? = metric.decode(metric.encode(value))

    @Test
    fun `daytime skin minutes stay on the watch`() {
        assertFalse(WearMetrics.SKIN_TEMPERATURE_DAY.key in WearMetrics.ALL.map { it.key })
    }

    @Test
    fun `the day skin series keeps the week the skin now card charts`() {
        assertTrue(WearMetrics.SKIN_TEMPERATURE_DAY.retentionMillis >= WearMetric.WEEK_MILLIS)
    }
}
