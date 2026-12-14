package tech.mmarca.openwatch.wear

import android.os.Handler
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wear.sources.SkinReading
import tech.mmarca.openwatch.wear.sources.SpotSource

/**
 * The held minutes of an on-change source are written at the heart rate's wake-ups. In doze a
 * `Handler` delay counts only the processor's awake time, a few dozen milliseconds every 40 s,
 * so a minute timer alone wrote a 38 min silence only when the next point came (Pixel Watch 5,
 * 2026-11-29): a phone syncing inside it saw the night end and imported it in two runs.
 */
@RunWith(AndroidJUnit4::class)
class SkinTemperatureWakeTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val store = MetricStore(context, name = null)
    private val wakeSync = SensorWakeSync(context, DebugProtocol.off(), FakeSensorPort(WatchHardware(emptyList())))
    private val minute = 60_000L

    /** A whole minute, so nothing here depends on when the test runs. */
    private val m = 1_795_953_300_000L
    private var clock = m + 30_000

    /** Hands the test the recorder's thread and sink, to deliver points on it as the sensor would. */
    private class Source : SpotSource<SkinReading> {
        lateinit var handler: Handler
        lateinit var sink: SpotSource.Sink<SkinReading>
        override val isAvailable = true
        override fun start(handler: Handler, sink: SpotSource.Sink<SkinReading>): Boolean {
            this.handler = handler
            this.sink = sink
            return true
        }
        override fun stop() = Unit
    }

    private val source = Source()
    private val recorder = SkinTemperatureRecorder(
        store,
        source,
        DebugProtocol.off(),
        holdLastMillis = 90 * minute,
        wakeSync = wakeSync,
        now = { clock },
    )

    @After
    fun tearDown() {
        recorder.stop()
        wakeSync.release()
        store.close()
    }

    private fun skin(at: Long, celsius: Float) = SkinReading(at, celsius, Float.NaN, measured = true)

    /** Delivers [point] on the recorder's thread and waits until it is handled. */
    private fun deliver(point: SkinReading) {
        source.handler.post { source.sink.onReadings(listOf(point)) }
        drain()
    }

    /** Waits until the recorder's thread has run everything posted to it so far. */
    private fun drain() {
        val done = CountDownLatch(1)
        source.handler.post { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
    }

    private fun wake(at: Long) {
        clock = at
        wakeSync.onWake()
        drain()
    }

    private fun rows() = store.since(WearMetrics.SKIN_TEMPERATURE, 0L, 1_000)

    @Test
    fun `a heart rate wake-up writes the held minutes up to the wake-up before it`() {
        recorder.setEnabled(true)
        deliver(skin(m - 10 * minute + 1_000, 34.0f))
        // The first wake-up only marks the time; the minute timer is a minute away.
        wake(m + 30_000)
        assertEquals(0, rows().size)
        wake(m + 70_000)
        // Up to the previous wake-up's minute: the point's own and the nine silent ones after it.
        assertEquals((-10..-1).map { m + it * minute }, rows().map { it.epochMillis })
    }

    @Test
    fun `a point that waited for the wake-up is not overtaken by the tick`() {
        recorder.setEnabled(true)
        deliver(skin(m - 5 * minute + 1_000, 34.0f))
        wake(m + 20_000)
        // The value changed at m + 50 s and waits in the sensor's buffer for the next wake-up.
        wake(m + minute + 5_000)
        assertTrue("its minute is not written with the old value", rows().none { it.epochMillis == m })
        deliver(skin(m + 50_000, 34.4f))
        wake(m + minute + 45_000)
        assertEquals(3440, rows().single { it.epochMillis == m }.skin100)
    }

    @Test
    fun `a plan that switches all-day off and stops the recorder writes its open minutes to the day`() {
        recorder.apply(skinPlan(allDay = true))
        deliver(skin(m + 1_000, 34.0f))
        val worker = source.handler.looper.thread
        recorder.apply(skinPlan(allDay = false, skin = false))
        worker.join(5_000)
        assertEquals(emptyList<Long>(), rows().map { it.epochMillis })
        assertEquals(listOf(m), store.since(WearMetrics.SKIN_TEMPERATURE_DAY, 0L, 1_000).map { it.epochMillis })
    }

    @Test
    fun `a stopped recorder leaves the wake-ups`() {
        recorder.setEnabled(true)
        assertEquals(1, wakeSync.wakeListenerCount)
        recorder.stop()
        assertEquals(0, wakeSync.wakeListenerCount)
    }
}
