package tech.mmarca.openwatch.devices.alarm

import org.junit.Assert.assertEquals
import org.junit.Test

class MergeAlarmSamplesTest {

    private fun at(t: Long, setFor: Long? = null) = AlarmClockSample(t, setFor)

    @Test fun `a watch without samples changes nothing`() {
        val phone = listOf(at(1_000L, 9_000L), at(2_000L))
        assertEquals(phone, mergeAlarmSamples(phone, emptyList()))
    }

    @Test fun `neither source has a sample`() {
        assertEquals(emptyList<AlarmClockSample>(), mergeAlarmSamples(emptyList(), emptyList()))
    }

    @Test fun `phone only keeps its samples as they are`() {
        val phone = listOf(at(1_000L), at(2_000L, 9_000L))
        assertEquals(phone, mergeAlarmSamples(phone, emptyList()))
    }

    @Test fun `watch only is the watch's samples`() {
        val watch = listOf(at(1_000L, 9_000L), at(2_000L))
        assertEquals(watch, mergeAlarmSamples(emptyList(), watch))
    }

    @Test fun `an alarm only the watch knows makes the phone's later look say set, with the phone's own time`() {
        val phone = listOf(at(5_000L))
        val watch = listOf(at(4_000L, 9_000L))
        assertEquals(listOf(at(4_000L, 9_000L), at(5_000L, 9_000L)), mergeAlarmSamples(phone, watch))
    }

    @Test fun `an alarm only the phone knows makes the watch's later look say set`() {
        val phone = listOf(at(4_000L, 9_000L))
        val watch = listOf(at(5_000L))
        assertEquals(listOf(at(4_000L, 9_000L), at(5_000L, 9_000L)), mergeAlarmSamples(phone, watch))
    }

    @Test fun `an alarm that has rung by the time of a look is not carried over to it`() {
        val phone = listOf(at(10_000L))
        val watch = listOf(at(4_000L, 9_000L))
        assertEquals(listOf(at(4_000L, 9_000L), at(10_000L)), mergeAlarmSamples(phone, watch))
    }

    @Test fun `a look from before the other source's first one is not changed by it`() {
        val phone = listOf(at(1_000L))
        val watch = listOf(at(4_000L, 9_000L))
        assertEquals(listOf(at(1_000L), at(4_000L, 9_000L)), mergeAlarmSamples(phone, watch))
    }

    @Test fun `both sources set keep both looks, ordered by time`() {
        val phone = listOf(at(3_000L, 9_000L), at(1_000L, 9_000L))
        val watch = listOf(at(2_000L, 8_000L))
        assertEquals(listOf(at(1_000L, 9_000L), at(2_000L, 8_000L), at(3_000L, 9_000L)), mergeAlarmSamples(phone, watch))
    }

    @Test fun `two looks at one time say set when either does`() {
        assertEquals(listOf(at(1_000L, 9_000L)), mergeAlarmSamples(listOf(at(1_000L)), listOf(at(1_000L, 9_000L))))
    }
}
