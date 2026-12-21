package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WearLinkPulseWaveTest {

    private val window = WearLinkPulseWave(
        epochMillis = 1_796_138_237_074,
        beats = 24,
        detectedBeats = 26,
        quality100 = 87,
        intervalMillis = 812,
        rise10 = 1_960,
        widthHalf10 = 3_400,
        bOverA1000 = -640,
        augmentation1000 = -310,
        motion1000 = 42,
    )

    @Test
    fun `a window survives the line`() {
        val line = WearLinkPulseWaves.format(window)
        assertEquals("PW 1796138237074 24 26 87 812 1960 3400 -640 -310 42", line)
        assertEquals(window, WearLinkPulseWaves.parse(line))
    }

    @Test
    fun `a window of low confidence survives the line with its percent`() {
        val low = window.copy(quality100 = 43, onDemand = true)
        val line = WearLinkPulseWaves.format(low)
        assertEquals("PW 1796138237074 24 26 43 812 1960 3400 -640 -310 42 D", line)
        assertEquals(low, WearLinkPulseWaves.parse(line))
        assertNull(WearLinkPulseWaves.parse(line.replace(" 43 ", " 101 ")))
    }

    @Test
    fun `an on-demand window carries its flag, and a daytime one has none`() {
        val line = WearLinkPulseWaves.format(window.copy(onDemand = true))
        assertEquals("PW 1796138237074 24 26 87 812 1960 3400 -640 -310 42 D", line)
        assertEquals(window.copy(onDemand = true), WearLinkPulseWaves.parse(line))
        assertEquals(false, WearLinkPulseWaves.parse(WearLinkPulseWaves.format(window))!!.onDemand)
    }

    @Test
    fun `an older phone's reading of the flagged line is the daytime window's fields`() {
        // The older parser takes the first eleven fields and ignores the rest.
        val fields = WearLinkPulseWaves.format(window.copy(onDemand = true)).split(' ')
        assertEquals(window, WearLinkPulseWaves.parse(fields.take(11).joinToString(" ")))
    }

    @Test
    fun `features that were not found stay none`() {
        val bare = window.copy(widthHalf10 = null, bOverA1000 = null, augmentation1000 = null, motion1000 = null)
        assertEquals("PW 1796138237074 24 26 87 812 1960 - - - -", WearLinkPulseWaves.format(bare))
        assertEquals(bare, WearLinkPulseWaves.parse(WearLinkPulseWaves.format(bare)))
    }

    @Test
    fun `fields after the known ones are ignored`() {
        assertEquals(window, WearLinkPulseWaves.parse(WearLinkPulseWaves.format(window) + " 7 x"))
    }

    @Test
    fun `a line that is broken gives nothing`() {
        assertNull(WearLinkPulseWaves.parse("PW 1796138237074 24 26 87 812 1960 3400 -640 -310"))
        assertNull(WearLinkPulseWaves.parse("RD 1796138237074 24 26 87 812 1960 3400 -640 -310 42"))
        assertNull(WearLinkPulseWaves.parse("PW x 24 26 87 812 1960 3400 -640 -310 42"))
        assertNull(WearLinkPulseWaves.parse("PW 1796138237074 24 26 187 812 1960 3400 -640 -310 42"))
        assertNull(WearLinkPulseWaves.parse("PW 1796138237074 24 20 87 812 1960 3400 -640 -310 42"))
        assertNull(WearLinkPulseWaves.parse("PW 1796138237074 24 26 87 812 1960 abc -640 -310 42"))
    }

    @Test
    fun `a feature out of its range is left unknown, the rest holds`() {
        val parsed = WearLinkPulseWaves.parse("PW 1796138237074 24 26 87 812 1960 3400 640 -310 42")!!
        assertNull(parsed.bOverA1000)
        assertEquals(-310, parsed.augmentation1000)
    }
}
