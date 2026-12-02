package tech.mmarca.openwatch.wear

import android.app.Application
import android.os.Handler
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wear.sources.BedtimeSignal

/**
 * The accelerometer's own rate, loose while [SleepMinuteRecorder] sees no
 * hold and tightened once one actually holds, following [BatchingProfile]'s
 * two sampling constants. Driven through a fake of the watch's own bedtime
 * switch ([BedtimeSignal]), the simplest lever that reaches [BedtimeHold]
 * without needing a full, organic [SleepHold] to run.
 */
@RunWith(AndroidJUnit4::class)
class SleepMinuteRecorderTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = MetricStore(app, name = null)

    private val galaxy = WatchHardware(
        listOf(
            SensorFacts(0, WatchHardware.ACCELEROMETER, wakeUp = false, fifoMax = 300, name = "accelerometer"),
            SensorFacts(1, WatchHardware.HEART_RATE, wakeUp = true, fifoMax = 600, name = "heart rate, batched"),
        ),
    )

    /** The watch's own bedtime switch, under the test's control; `observe`'s callback is posted onto the recorder's own handler, as a real one would. */
    private class FakeBedtimeSignal(initial: Boolean?) : BedtimeSignal {
        @Volatile private var value: Boolean? = initial
        private var handler: Handler? = null
        private var onChange: (() -> Unit)? = null

        override fun read(): Boolean? = value

        override fun observe(handler: Handler, onChange: () -> Unit): AutoCloseable {
            this.handler = handler
            this.onChange = onChange
            return AutoCloseable { this.handler = null; this.onChange = null }
        }

        fun set(value: Boolean?) {
            this.value = value
            handler?.post { onChange?.invoke() }
        }
    }

    private val port = FakeSensorPort(galaxy)
    private val signal = FakeBedtimeSignal(initial = false)
    private val recorder = SleepMinuteRecorder(
        app, store, WearLinkState(), DebugProtocol.off(), port, BatchingProfile.decide(galaxy),
        isHeartRateRecording = { true }, bedtimeSignal = signal,
    )

    @After
    fun close() {
        recorder.stop()
        store.close()
    }

    /** Starts the recorder and lets its first [SleepMinuteRecorder]'s hold decision run; its handler. */
    private fun started(): Handler {
        assertTrue(recorder.start())
        val handler = port.of("sleepMinutes").handler
        port.settle(handler)
        return handler
    }

    private fun sampling() = port.of("sleepMinutes").sampling

    private fun registrations() = port.history.count { it.tag == "sleepMinutes" }

    @Test
    fun `the accelerometer runs loose while idle and tightens for as long as a hold holds`() {
        val handler = started()
        assertEquals(BatchingProfile.ACCELEROMETER_IDLE_SAMPLING_MICROS, sampling())
        assertEquals(40_000_000, port.of("sleepMinutes").latencyMicros)
        assertFalse(recorder.isSleepHolding)

        signal.set(true)
        port.settle(handler)
        port.completeFlush("sleepMinutes")
        assertEquals(BatchingProfile.ACCELEROMETER_SAMPLING_MICROS, sampling())
        assertEquals(40_000_000, port.of("sleepMinutes").latencyMicros)
        assertTrue(recorder.isSleepHolding)

        signal.set(false)
        port.settle(handler)
        port.completeFlush("sleepMinutes")
        assertEquals(BatchingProfile.ACCELEROMETER_IDLE_SAMPLING_MICROS, sampling())
        assertFalse(recorder.isSleepHolding)

        recorder.stop()
        assertTrue(port.held.isEmpty())
    }

    @Test
    fun `a switch hands over the buffered readings first, so unregistering drops none`() {
        val handler = started()

        signal.set(true)
        port.settle(handler)
        assertTrue("the buffer is asked for", recorder in port.flushed)
        assertEquals("no switch before the flush is done", BatchingProfile.ACCELEROMETER_IDLE_SAMPLING_MICROS, sampling())

        port.completeFlush("sleepMinutes")
        assertEquals(BatchingProfile.ACCELEROMETER_SAMPLING_MICROS, sampling())
    }

    @Test
    fun `a flush that never completes still lets the switch happen`() {
        val handler = started()

        signal.set(true)
        port.settle(handler)
        port.settle(handler, Duration.ofSeconds(3))
        assertEquals(BatchingProfile.ACCELEROMETER_SAMPLING_MICROS, sampling())
    }

    @Test
    fun `the same holding again registers no further`() {
        val handler = started()
        signal.set(true)
        port.settle(handler)
        port.completeFlush("sleepMinutes")
        val afterFirstHold = registrations()

        // noteWorn runs the hold decision unconditionally; bedtime stays on, so holding is unchanged.
        recorder.noteWorn(System.currentTimeMillis(), worn = true)
        port.settle(handler)
        assertEquals(afterFirstHold, registrations())
        assertTrue("nothing asked for again", port.flushed.size == 1)
    }

    @Test
    fun `a refused switch is tried again, so the recorder is not left without its sensor`() {
        val handler = started()
        signal.set(true)
        port.settle(handler)
        port.refuses = true
        port.completeFlush("sleepMinutes")
        assertTrue("both rates refused: nothing is registered", port.held.isEmpty())
        assertTrue(recorder.isRunning)

        port.refuses = false
        port.settle(handler, Duration.ofSeconds(61))
        assertEquals(BatchingProfile.ACCELEROMETER_SAMPLING_MICROS, sampling())
    }
}
