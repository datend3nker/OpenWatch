package tech.mmarca.openwatch.devices.alarm

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.devices.FakeSharedPreferences

class WatchAlarmSampleStoreTest {

    private val prefs = FakeSharedPreferences()

    @Test fun `samples are kept oldest first and a new store reads them back`() {
        val store = WatchAlarmSampleStore(prefs)
        store.add(listOf(AlarmClockSample(2_000L, null), AlarmClockSample(1_000L, 9_000L)))
        val expected = listOf(AlarmClockSample(1_000L, 9_000L), AlarmClockSample(2_000L, null))
        assertEquals(expected, store.samplesFlow.value)
        assertEquals(expected, WatchAlarmSampleStore(prefs).samplesFlow.value)
    }

    @Test fun `the same look sent twice is kept once, the later line replacing the earlier`() {
        val store = WatchAlarmSampleStore(prefs)
        store.add(listOf(AlarmClockSample(1_000L, 9_000L)))
        store.add(listOf(AlarmClockSample(1_000L, 9_000L), AlarmClockSample(3_000L, null)))
        assertEquals(listOf(AlarmClockSample(1_000L, 9_000L), AlarmClockSample(3_000L, null)), store.samplesFlow.value)
    }

    @Test fun `only the newest samples stay and a look without a time is dropped`() {
        val store = WatchAlarmSampleStore(prefs)
        store.add((1L..250L).map { AlarmClockSample(it * 1_000L, null) } + AlarmClockSample(0L, 5L))
        assertEquals(WatchAlarmSampleStore.MAX_SAMPLES, store.samplesFlow.value.size)
        assertEquals(51_000L, store.samplesFlow.value.first().sampledAtMillis)
        assertEquals(250_000L, store.samplesFlow.value.last().sampledAtMillis)
    }

    @Test fun `nothing sent changes nothing`() {
        val store = WatchAlarmSampleStore(prefs)
        store.add(emptyList())
        assertEquals(emptyList<AlarmClockSample>(), store.samplesFlow.value)
    }
}
