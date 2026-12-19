package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLinkAlarmSampleTest {

    private val set = WearLinkAlarmSample(sampledAtMillis = 1_700_000_000_000, setForMillis = 1_700_030_000_000)
    private val none = WearLinkAlarmSample(sampledAtMillis = 1_700_000_060_000, setForMillis = null)

    @Test
    fun `a look with an alarm and a look without one survive the line`() {
        assertEquals("AL 1700000000000 1700030000000", WearLinkAlarmSamples.format(set))
        assertEquals("AL 1700000060000 -", WearLinkAlarmSamples.format(none))
        assertEquals(set, WearLinkAlarmSamples.parse(WearLinkAlarmSamples.format(set)))
        assertEquals(none, WearLinkAlarmSamples.parse(WearLinkAlarmSamples.format(none)))
        assertTrue(set.alarmSet)
        assertFalse(none.alarmSet)
    }

    @Test
    fun `fields after the known ones are ignored, so a newer watch's line still reads`() {
        assertEquals(set, WearLinkAlarmSamples.parse(WearLinkAlarmSamples.format(set) + " 7 x"))
    }

    @Test
    fun `a line that is not a well-formed look is refused`() {
        assertNull(WearLinkAlarmSamples.parse(""))
        assertNull(WearLinkAlarmSamples.parse("AL 1700000000000"))
        assertNull(WearLinkAlarmSamples.parse("PW 1700000000000 -"))
        assertNull(WearLinkAlarmSamples.parse("AL 0 -"))
        assertNull(WearLinkAlarmSamples.parse("AL abc -"))
        assertNull(WearLinkAlarmSamples.parse("AL 1700000000000 soon"))
        assertNull(WearLinkAlarmSamples.parse("AL 1700000000000 0"))
    }

    @Test
    fun `the series key is its own and the entries line is untouched`() {
        assertEquals("al", WearLinkProtocol.CAP_ALARM_SAMPLES)
        assertEquals(WearLinkProtocol.CAP_ALARM_SAMPLES, WearLinkProtocol.CAP_ALARM_SAMPLES.lowercase())
        val all = listOf(
            WearLinkProtocol.CAP_ENTRIES, WearLinkProtocol.CAP_RUN_DYNAMICS, WearLinkProtocol.CAP_PULSE_WAVE,
            WearLinkProtocol.CAP_ECG, WearLinkProtocol.CAP_ECG_TRACE, WearLinkProtocol.CAP_ALARM_SAMPLES,
        )
        assertEquals(all.size, all.toSet().size)
    }
}
