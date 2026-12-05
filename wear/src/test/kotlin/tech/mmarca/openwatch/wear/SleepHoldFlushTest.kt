package tech.mmarca.openwatch.wear

import android.app.Application
import android.os.Handler
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wear.sources.BedtimeSignal
import tech.mmarca.openwatch.wear.sources.MotionSource

/**
 * A sleep hold on a watch whose hub hands nothing over by itself: the heart
 * rate sensor cannot wake the watch and no batch arrives at its latency, as
 * reported of a OnePlus Watch 2R (issue #115). Under the lasting lock the
 * recorder asks for every buffer on a timer and closes the minutes itself.
 */
@RunWith(AndroidJUnit4::class)
class SleepHoldFlushTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = MetricStore(app, name = null)

    /** The sensors of the report, as far as the hold reads them: nothing that wakes, a 76-second accelerometer buffer. */
    private val silentHub = WatchHardware(
        listOf(
            SensorFacts(0, WatchHardware.ACCELEROMETER, wakeUp = false, fifoMax = 950, maxDelayMicros = 80_000, name = "accelerometer"),
            SensorFacts(1, WatchHardware.HEART_RATE, wakeUp = false, fifoMax = 40_960, mode = 1, name = "heart rate"),
        ),
    )
    private val port = FakeSensorPort(silentHub)

    private class Bedtime(var on: Boolean) : BedtimeSignal {
        var changed: () -> Unit = {}

        override fun read(): Boolean = on

        override fun observe(handler: Handler, onChange: () -> Unit): AutoCloseable {
            changed = { handler.post(onChange) }
            return AutoCloseable { changed = {} }
        }
    }

    private val bedtime = Bedtime(on = true)
    private var heartRateFlushes = 0

    /** A vendor's collector: accepts or refuses the start, and hands over what a test gives it. */
    private class FakeMotion(var accepts: Boolean = true) : MotionSource {
        var sink: MotionSource.Sink? = null
        var starts = 0

        override fun start(handler: Handler, sink: MotionSource.Sink): Boolean {
            starts++
            if (accepts) this.sink = sink
            return accepts
        }

        override fun stop() {
            sink = null
        }
    }

    private val motion = FakeMotion()

    private fun plan(platformMotion: Boolean) = RecorderPlan.Plan(
        heartRate = HeartRateInterval.EVERY_10_SECONDS,
        heartRateSource = MeasurementSource.SAMSUNG_PLATFORM,
        heartRateLive = false,
        steps = true,
        sleepMinutes = true,
        platformMotion = platformMotion,
        ascent = true,
        nightHrv = true,
        skinTemperature = false,
        spo2 = false,
    )

    private fun recorder(synced: Boolean = false) = SleepMinuteRecorder(
        app, store, WearLinkState(), DebugProtocol.off(), port, BatchingProfile.decide(silentHub),
        isHeartRateRecording = { true },
        syncedHold = { synced },
        flushHeartRate = { heartRateFlushes++ },
        bedtimeSignal = bedtime,
        motion = motion,
    )

    private val threads = ArrayList<SleepMinuteRecorder>()

    private fun started(recorder: SleepMinuteRecorder): Handler {
        threads += recorder
        assertTrue(recorder.start())
        return port.of("sleepMinutes").handler.also { port.settle(it) }
    }

    @After
    fun close() {
        threads.forEach { it.stop() }
        store.close()
    }

    @Test
    fun `under the lasting lock every buffer is asked for twice a minute, with no reading arriving`() {
        val recorder = recorder()
        val handler = started(recorder)
        assertTrue(recorder.holdsLastingLock)
        assertEquals("nothing is asked before the first tick", 0, port.flushed.size)

        port.settle(handler, after = Duration.ofSeconds(31))
        assertEquals(listOf(recorder), port.flushed.toList())
        assertEquals(1, heartRateFlushes)

        port.settle(handler, after = Duration.ofSeconds(60))
        assertEquals(3, port.flushed.size)
        assertEquals(3, heartRateFlushes)
        assertTrue("the tick renews the lock", recorder.holdsLastingLock)
    }

    @Test
    fun `a minute with a heart rate and no accelerometer reading is still stored during the hold`() {
        val recorder = recorder()
        val handler = started(recorder)

        // The wall clock is not the test's to move: a reading of three minutes ago is a minute old enough to close.
        recorder.noteHeartRate(System.currentTimeMillis() - 3 * 60_000L, 52)
        port.settle(handler)
        assertEquals("no accelerometer reading arrives to close it", 0L, store.count(WearMetrics.SLEEP_MINUTES))

        port.settle(handler, after = Duration.ofSeconds(31))
        assertEquals(1L, store.count(WearMetrics.SLEEP_MINUTES))
    }

    @Test
    fun `the timer ends with the hold, and a synced hold has none`() {
        val recorder = recorder()
        val handler = started(recorder)
        bedtime.on = false
        bedtime.changed()
        port.settle(handler)
        assertFalse(recorder.holdsLastingLock)
        port.settle(handler, after = Duration.ofMinutes(2))
        assertEquals(0, port.flushed.size)
        recorder.stop()

        val syncedHandler = started(recorder(synced = true))
        port.settle(syncedHandler, after = Duration.ofMinutes(2))
        assertEquals(0, port.flushed.size)
        assertEquals(0, heartRateFlushes)
    }

    @Test
    fun `on the vendor's movement a hold takes no lock, reads its batches, and the accelerometer rests`() {
        val recorder = recorder()
        val handler = started(recorder)
        assertTrue(recorder.holdsLastingLock)

        recorder.apply(plan(platformMotion = true))
        port.settle(handler)
        assertTrue(recorder.motionFromPlatform)
        assertFalse("the accelerometer is not read beside it", port.held.any { it.tag == "sleepMinutes" })
        assertFalse("no lasting lock", recorder.holdsLastingLock)

        val minuteAgo = System.currentTimeMillis() - 3 * 60_000L
        recorder.noteHeartRate(minuteAgo, 52)
        // The collector delivers on the recorder's thread, after the pulse the minute already holds.
        handler.post {
            motion.sink!!.onAcceleration(minuteAgo, 0.0, 0.0, 1.0)
            motion.sink!!.onBatch()
        }
        port.settle(handler)
        assertEquals("the batch closes the minute", 1L, store.count(WearMetrics.SLEEP_MINUTES))
        assertEquals("and asks for the heart rate's batch", 1, heartRateFlushes)

        recorder.apply(plan(platformMotion = false))
        port.settle(handler)
        assertFalse(recorder.motionFromPlatform)
        assertTrue(port.held.any { it.tag == "sleepMinutes" })
        assertTrue(recorder.holdsLastingLock)
    }

    @Test
    fun `a collector that fails hands back to the accelerometer until the plan asks again`() {
        val recorder = recorder()
        val handler = started(recorder)
        recorder.apply(plan(platformMotion = true))
        port.settle(handler)

        // The sink is called on the handler's thread, as the source delivers.
        handler.post { motion.sink!!.onFailed("other") }
        port.settle(handler)
        assertFalse(recorder.motionFromPlatform)
        assertTrue(port.held.any { it.tag == "sleepMinutes" })

        recorder.apply(plan(platformMotion = true))
        port.settle(handler)
        assertEquals("not asked again while it failed", 1, motion.starts)

        recorder.apply(plan(platformMotion = false))
        recorder.apply(plan(platformMotion = true))
        port.settle(handler)
        assertEquals(2, motion.starts)
        assertTrue(recorder.motionFromPlatform)
    }

    @Test
    fun `a collector that refuses at once leaves the accelerometer in place`() {
        motion.accepts = false
        val recorder = recorder()
        val handler = started(recorder)
        recorder.apply(plan(platformMotion = true))
        port.settle(handler)

        assertFalse(recorder.motionFromPlatform)
        assertTrue(port.held.any { it.tag == "sleepMinutes" })
        assertTrue(recorder.holdsLastingLock)
    }

    @Test
    fun `a stop and a start at once take the vendor's movement up again`() {
        val recorder = recorder()
        started(recorder)
        recorder.apply(plan(platformMotion = true))
        port.settle(port.of("sleepMinutes").handler)
        assertTrue(recorder.motionFromPlatform)

        recorder.stop()
        recorder.apply(plan(platformMotion = true))
        port.settle(port.of("sleepMinutes").handler)
        assertEquals(2, motion.starts)
        assertTrue(recorder.motionFromPlatform)
        assertTrue("the new run's collector delivers", motion.sink != null)
    }

    @Test
    fun `the minutes an earlier run held today are carried on, not counted from zero`() {
        app.getSharedPreferences("sleep_hold_budget", 0).edit()
            .putString("date", LocalDate.now().toString())
            .putLong("lock_min", 300)
            .putLong("synced_min", 0)
            .commit()

        val recorder = recorder()
        started(recorder)

        assertEquals(300L, recorder.holdBudget.today(System.currentTimeMillis()).lockMinutes)
        assertEquals(300L, app.getSharedPreferences("sleep_hold_budget", 0).getLong("lock_min", -1))
    }
}
