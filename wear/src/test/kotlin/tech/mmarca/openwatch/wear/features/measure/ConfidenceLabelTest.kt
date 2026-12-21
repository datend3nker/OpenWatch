package tech.mmarca.openwatch.wear.features.measure

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.wear.R

class ConfidenceLabelTest {

    @Test
    fun `the plain word follows the thresholds`() {
        assertEquals(R.string.measure_confidence_high, confidenceLabel(82))
        assertEquals(R.string.measure_confidence_high, confidenceLabel(75))
        assertEquals(R.string.measure_confidence_medium, confidenceLabel(62))
        assertEquals(R.string.measure_confidence_medium, confidenceLabel(50))
        assertEquals(R.string.measure_confidence_low, confidenceLabel(43))
    }
}
