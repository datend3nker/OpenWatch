package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.signal.PulseWaveWindow
import tech.mmarca.openwatch.wearlink.WearLinkPulseWaves

class PulseWaveRowTest {

    private fun window(width: Double? = 341.26, augmentation: Double? = -0.31) = PulseWaveWindow(
        beats = emptyList(), detectedBeats = 26, signalQuality = 0.874, motionLevel = null,
        intervalMillis = 811.6, riseMillis = 196.04, widthHalfMillis = width, bOverA = -0.6403, augmentationProxy = augmentation,
    )

    @Test
    fun `the figures go out in the link's units and the line parses back`() {
        // No beats in the list here, so the beat count is clamped to its floor of one.
        val row = PulseWaveRow.of(1_700_000_000_000, window(), motionLevel = 0.0423)
        assertEquals(874.0 / 10, row.quality100.toDouble(), 0.5)
        assertEquals(812, row.intervalMillis)
        assertEquals(1_960, row.rise10)
        assertEquals(3_413, row.widthHalf10)
        assertEquals(-640, row.bOverA1000)
        assertEquals(-310, row.augmentation1000)
        assertEquals(42, row.motion1000)
        assertEquals(row, WearLinkPulseWaves.parse(WearLinkPulseWaves.format(row)))
    }

    @Test
    fun `a feature that was not found stays none and no motion reading stays none`() {
        val row = PulseWaveRow.of(1_700_000_000_000, window(width = null, augmentation = null), motionLevel = null)
        assertNull(row.widthHalf10)
        assertNull(row.augmentation1000)
        assertNull(row.motion1000)
    }
}
