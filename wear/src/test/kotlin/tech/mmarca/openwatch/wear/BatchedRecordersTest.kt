package tech.mmarca.openwatch.wear

import android.app.Application
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wear.sources.HeartRateSource
import tech.mmarca.openwatch.wearlink.HeartRateInterval

/**
 * How the batched recorders register on a watch, from its sensors as facts:
 * the variant each takes, its sampling, and the one latency they share, so
 * their batches arrive in one wake-up. The sensors are what a Galaxy Watch
 * lists of them: both variants of the heart rate, the rest non-waking.
 */
@RunWith(AndroidJUnit4::class)
class BatchedRecordersTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = MetricStore(app, name = null)

    private val galaxy = WatchHardware(
        listOf(
            SensorFacts(0, WatchHardware.ACCELEROMETER, wakeUp = false, fifoMax = 300, name = "accelerometer"),
            SensorFacts(1, WatchHardware.HEART_RATE, wakeUp = false, name = "heart rate"),
            SensorFacts(2, WatchHardware.HEART_RATE, wakeUp = true, fifoMax = 600, name = "heart rate, batched"),
            SensorFacts(3, WatchHardware.PRESSURE, wakeUp = false, fifoMax = 300, name = "barometer"),
        ),
    )

    private val sink = object : HeartRateSource.Sink {
        override fun onReading(epochMillis: Long, bpm: Int) = Unit

        override fun onNoContact(epochMillis: Long) = Unit

        override fun onFailed(why: String) = Unit

        override fun onBatch() = Unit
    }

    @After
    fun close() = store.close()

    @Test
    fun `the heart rate takes the waking variant, batched at the shared latency or live without one`() {
        val port = FakeSensorPort(galaxy)
        val source = SensorHeartRateSource(app, DebugProtocol.off(), port, BatchingProfile.decide(galaxy))
        val handler = Handler(Looper.getMainLooper())

        assertTrue(source.isAvailable)
        assertTrue(source.start(HeartRateInterval.EVERY_10_SECONDS, handler, sink, live = false))
        with(port.of("heartRate")) {
            assertEquals("heart rate, batched", sensor.name)
            assertEquals(1_000_000, sampling)
            assertEquals(40_000_000, latencyMicros)
        }
        source.stop()
        assertTrue(port.held.isEmpty())

        assertTrue(source.start(HeartRateInterval.EVERY_10_SECONDS, handler, sink, live = true))
        assertEquals(0, port.of("heartRateLive").latencyMicros)
        source.stop()
    }

    @Test
    fun `a watch whose heart rate cannot wake it records from the variant it has, and one without the sensor has no source`() {
        val plain = WatchHardware(listOf(SensorFacts(0, WatchHardware.HEART_RATE, wakeUp = false, name = "heart rate")))
        val port = FakeSensorPort(plain)
        val source = SensorHeartRateSource(app, DebugProtocol.off(), port, BatchingProfile.decide(plain))

        assertTrue(source.start(HeartRateInterval.EVERY_10_SECONDS, Handler(Looper.getMainLooper()), sink, live = false))
        assertEquals("heart rate", port.of("heartRate").sensor.name)
        source.stop()

        val none = SensorHeartRateSource(app, DebugProtocol.off(), FakeSensorPort(WatchHardware.NONE), BatchingProfile.decide(WatchHardware.NONE))
        assertFalse(none.isAvailable)
        assertFalse(none.start(HeartRateInterval.EVERY_10_SECONDS, Handler(Looper.getMainLooper()), sink, live = false))
    }

    @Test
    fun `the barometer is read once a second at the shared latency, and a watch without one records no ascent`() {
        val port = FakeSensorPort(galaxy)
        val recorder = AscentRecorder(app, store, DebugProtocol.off(), port, BatchingProfile.decide(galaxy))

        assertTrue(recorder.hasSensor)
        assertTrue(recorder.start())
        with(port.of("ascent")) {
            assertEquals("barometer", sensor.name)
            assertEquals(1_000_000, sampling)
            assertEquals(40_000_000, latencyMicros)
        }
        recorder.stop()
        assertTrue(port.held.isEmpty())

        val none = AscentRecorder(app, store, DebugProtocol.off(), FakeSensorPort(WatchHardware.NONE), BatchingProfile.decide(WatchHardware.NONE))
        assertFalse(none.hasSensor)
        assertFalse(none.start())
    }

    @Test
    fun `the sleep minutes read the accelerometer five times a second at the shared latency, and stop with their registration`() {
        val port = FakeSensorPort(galaxy)
        val recorder = SleepMinuteRecorder(app, store, WearLinkState(), DebugProtocol.off(), port, BatchingProfile.decide(galaxy), isHeartRateRecording = { true })

        assertTrue(recorder.hasSensor)
        assertTrue(recorder.start())
        with(port.of("sleepMinutes")) {
            assertEquals("accelerometer", sensor.name)
            assertEquals(200_000, sampling)
            assertEquals(40_000_000, latencyMicros)
        }
        assertTrue(recorder.isRunning)
        recorder.stop()
        assertTrue(port.held.isEmpty())
        assertFalse(recorder.isRunning)
    }

    @Test
    fun `a registration the watch refuses leaves a recorder stopped`() {
        val port = FakeSensorPort(galaxy).apply { refuses = true }

        assertFalse(AscentRecorder(app, store, DebugProtocol.off(), port, BatchingProfile.decide(galaxy)).start())
        val sleep = SleepMinuteRecorder(app, store, WearLinkState(), DebugProtocol.off(), port, BatchingProfile.decide(galaxy), isHeartRateRecording = { true })
        assertFalse(sleep.start())
        assertFalse(sleep.isRunning)
    }
}
