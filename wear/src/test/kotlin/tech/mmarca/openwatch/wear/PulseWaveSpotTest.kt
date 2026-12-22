package tech.mmarca.openwatch.wear

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wear.sources.RawPpgWindow
import tech.mmarca.openwatch.wear.sources.RawPpgWindowSource
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** The "measure now" window over fake sources, a virtual clock that moves a second a look, and synthetic data. */
@RunWith(AndroidJUnit4::class)
class PulseWaveSpotTest {

    private var now = 1_000_000L
    private val clock = { now.also { now += 1_000L } }

    /** The accelerometer's clock is another one than the epoch's. */
    private val elapsed = { now - ELAPSED_OFFSET }
    private val kept = ArrayList<WearLinkPulseWave>()
    private val claim = SensorClaim()
    private var busy = false
    private var writeOk = true

    /** 25 Hz, 800 ms between pulses, 60 s. */
    private class FakeRaw(private val available: Boolean = true) : RawPpgWindowSource {
        var cancelled = 0
        override val isAvailable = available
        override fun begin(handler: android.os.Handler, startMillis: Long) = true
        override fun takeWindow(): RawPpgWindow {
            val times = DoubleArray(1500) { 1_000.0 + it * 40.0 }
            val values = DoubleArray(1500) { i ->
                val phase = (i * 40.0) % 800.0
                val pulse = if (phase < 200.0) 0.5 * (1 - cos(PI * phase / 200.0)) else exp(-(phase - 200.0) / 250.0)
                100_000.0 + 20_000.0 * pulse
            }
            return RawPpgWindow(times, values)
        }
        override fun cancel() { cancelled++ }
    }

    /** Hands readings spanning the whole run at once; [noisyAfter] makes them move from that time on. */
    private fun motion(noisyAfter: Long = Long.MAX_VALUE) = SpotSensor<Motion> { onReading ->
        for (i in 0 until 1500) {
            val t = 985_000L - ELAPSED_OFFSET + i * 100L
            onReading(Motion(t, 9.81 + if (t > noisyAfter) 3.0 * sin(i * 0.9) else 0.01 * sin(i * 0.7)))
        }
        AutoCloseable { }
    }

    private fun spot(raw: RawPpgWindowSource?, motion: SpotSensor<Motion>? = motion(), contact: LiveHeartRate.Reading? = null) = PulseWaveSpot(
        source = { raw },
        heartRate = { SpotSensor { onReading -> contact?.let(onReading); AutoCloseable { } } },
        motion = { motion },
        claim = claim,
        busy = { busy },
        keep = { writeOk.also { ok -> if (ok) kept += it } },
        debug = DebugProtocol.off(),
        clock = clock,
        elapsed = elapsed,
        windowMillis = 5_000L,
        restWaitMillis = 30_000L,
        tickMillis = 1L,
    )

    private companion object {
        const val ELAPSED_OFFSET = 900_000L
    }

    private fun run(spot: PulseWaveSpot): SpotEvent = runBlocking { spot.run { } }

    @Test
    fun `a rested arm gives one on-demand row and the pulse`() {
        val result = run(spot(FakeRaw())) as SpotEvent.Result
        assertEquals(75.0, result.value, 2.0)
        assertEquals(1, kept.size)
        assertTrue(kept.single().onDemand)
        assertEquals(kept.single().quality100, result.confidencePercent)
        assertTrue("${result.confidencePercent}", result.confidencePercent!! >= 50)
        assertNull(claim.holder)
    }

    @Test
    fun `a refused write is a failure, not a result`() {
        writeOk = false
        val end = run(spot(FakeRaw()))
        assertEquals(SpotEvent.Failed(SpotFailure.FAILED), end)
        assertTrue(kept.isEmpty())
        assertNull(claim.holder)
    }

    @Test
    fun `an arm that moves ends it and keeps nothing`() {
        val end = run(spot(FakeRaw(), motion(noisyAfter = 990_000L - ELAPSED_OFFSET)))
        assertTrue(end.toString(), end is SpotEvent.Failed)
        assertTrue(kept.isEmpty())
        assertNull(claim.holder)
    }

    @Test
    fun `a watch without the raw signal is not supported`() {
        assertEquals(SpotEvent.Failed(SpotFailure.NOT_SUPPORTED), run(spot(FakeRaw(available = false))))
        assertEquals(SpotEvent.Failed(SpotFailure.NOT_SUPPORTED), run(spot(null)))
    }

    @Test
    fun `a busy watch is not taken`() {
        busy = true
        assertEquals(SpotEvent.Failed(SpotFailure.BUSY), run(spot(FakeRaw())))
        busy = false
        claim.take("other")
        assertEquals(SpotEvent.Failed(SpotFailure.BUSY), run(spot(FakeRaw())))
    }

    @Test
    fun `no contact is off body`() {
        assertEquals(SpotEvent.Failed(SpotFailure.OFF_BODY), run(spot(FakeRaw(), contact = LiveHeartRate.Reading.NoContact)))
    }
}
