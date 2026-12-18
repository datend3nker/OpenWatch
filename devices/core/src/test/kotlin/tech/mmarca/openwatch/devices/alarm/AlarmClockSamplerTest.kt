package tech.mmarca.openwatch.devices.alarm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.devices.FakeSharedPreferences

class AlarmClockSamplerTest {
    private var clock = 1_000L
    private var next: Long? = null
    private val prefs = FakeSharedPreferences()
    private fun sampler() = AlarmClockSampler(prefs, { next }, { clock })

    @Test fun `an alarm set and none are told apart and timestamped`() {
        val s = sampler()
        next = 5_000L
        assertTrue(s.sample().alarmSet)
        clock = 2_000L
        next = null
        assertFalse(s.sample().alarmSet)
        assertEquals(listOf(AlarmClockSample(1_000L, 5_000L), AlarmClockSample(2_000L, null)), sampler().samples())
    }

    @Test fun `the samples flow follows each sample`() {
        val s = sampler()
        next = 5_000L
        s.sample()
        assertEquals(listOf(AlarmClockSample(1_000L, 5_000L)), s.samplesFlow.value)
        assertEquals(s.samples(), sampler().samplesFlow.value)
    }

    @Test fun `the sample from before a time is not replaced by a later one`() {
        val s = sampler()
        next = 9_000L
        s.sample()
        clock = 3_000L
        next = null
        s.sample()
        assertEquals(9_000L, s.lastBefore(2_000L)?.setForMillis)
        assertNull(s.lastBefore(500L))
    }

    @Test fun `a failing lookup is no alarm and only the newest samples are kept`() {
        val s = AlarmClockSampler(prefs, { error("no service") }, { clock++ })
        repeat(AlarmClockSampler.MAX_SAMPLES + 5) { assertFalse(s.sample().alarmSet) }
        assertEquals(AlarmClockSampler.MAX_SAMPLES, s.samples().size)
    }
}
