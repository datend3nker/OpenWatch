package tech.mmarca.openwatch.wear

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSample

/** The sampler of the watch's alarm clock, over a real store. */
@RunWith(AndroidJUnit4::class)
class WatchAlarmSamplerTest {

    private val store = MetricStore(ApplicationProvider.getApplicationContext(), name = null)
    private var now = 1_791_616_222_062L
    private var next: Long? = null
    private var failing = false
    private val sampler = WatchAlarmSampler(store, { if (failing) error("no clock") else next }, { now })

    @After
    fun close() = store.close()

    private fun kept(): List<WearLinkAlarmSample> = store.since(WearMetrics.ALARM_SAMPLES, 0, 1_000)

    @Test
    fun `an alarm set and none are told apart and timestamped`() {
        next = now + 3_600_000L
        assertTrue(sampler.sample())
        now += WatchAlarmSampler.KEEP_MILLIS
        next = null
        assertTrue(sampler.sample())

        assertEquals(
            listOf(
                WearLinkAlarmSample(now - WatchAlarmSampler.KEEP_MILLIS, now - WatchAlarmSampler.KEEP_MILLIS + 3_600_000L),
                WearLinkAlarmSample(now, null),
            ),
            kept(),
        )
    }

    @Test
    fun `an unchanged alarm is not written again until the keep time has passed`() {
        assertTrue(sampler.sample())
        now += WatchAlarmSampler.KEEP_MILLIS - 1
        assertFalse(sampler.sample())
        now += 1
        assertTrue(sampler.sample())
        assertEquals(2, kept().size)
    }

    @Test
    fun `a changed alarm is written at once`() {
        assertTrue(sampler.sample())
        now += 1_000
        next = now + 60_000L
        assertTrue(sampler.sample())
        assertEquals(listOf(false, true), kept().map { it.alarmSet })
    }

    @Test
    fun `a clock that cannot be asked writes nothing`() {
        failing = true
        assertFalse(sampler.sample())
        assertEquals(emptyList<WearLinkAlarmSample>(), kept())
    }

    @Test
    fun `samples past their retention are dropped when a new one is written`() {
        assertTrue(sampler.sample())
        now += WearMetric.WEEK_MILLIS + 1_000L
        assertTrue(sampler.sample())
        assertEquals(listOf(now), kept().map { it.sampledAtMillis })
    }

    @Test
    fun `the retention bounds the rows, a look at most every ten minutes and a write at most twice an hour`() {
        var written = 0
        repeat(24 * 60) {
            now += 60_000L
            if (sampler.sample()) written++
        }
        assertTrue(written <= 49)
    }
}
