package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.signal.EcgHeartRate

class WearLinkEcgTest {

    private val start = 1_796_640_000_000L

    @Test
    fun `a recording survives the line, and one read from nothing too`() {
        val recording = WearLinkEcgRecording(start, 500, 15_000, 62, EcgHeartRate.Rhythm.REGULAR, 41, true)
        val line = WearLinkEcg.format(recording)
        assertEquals("EC 1796640000000 500 15000 62 REGULAR 41 1", line)
        assertEquals(recording, WearLinkEcg.parseRecording(line))

        val unread = recording.copy(bpm = null, rhythm = null, irregularity1000 = null, pWave = null)
        assertEquals("EC 1796640000000 500 15000 - - - -", WearLinkEcg.format(unread))
        assertEquals(unread, WearLinkEcg.parseRecording(WearLinkEcg.format(unread)))
    }

    @Test
    fun `a rhythm this build does not know is unknown, the rest of the recording stays`() {
        assertEquals(null, WearLinkEcg.parseRecording("EC 1796640000000 500 15000 62 FLUTTER 41 1 more")?.rhythm)
        assertEquals(62, WearLinkEcg.parseRecording("EC 1796640000000 500 15000 62 FLUTTER 41 1 more")?.bpm)
    }

    @Test
    fun `thirty seconds at 500 Hz are 120 chunks a quarter second apart, each under the line limit`() {
        val millivolts = FloatArray(15_000) { if (it == 7) Float.NaN else (it % 400 - 200) / 100f }
        val (recording, chunks) = WearLinkEcg.of(start, 500, millivolts, null)

        assertEquals(15_000, recording.sampleCount)
        assertEquals(120, chunks.size)
        assertEquals(start + 250, chunks[1].epochMillis)
        assertTrue(chunks.all { it.recordingMillis == start })
        for (chunk in chunks) {
            val line = WearLinkEcg.format(chunk)
            assertTrue(line.length < WearLinkProtocol.MAX_LINE_LENGTH)
            assertEquals(chunk, WearLinkEcg.parseChunk(line))
        }
        assertNull("a missing sample stays missing", chunks[0].microvolts[7])
        assertEquals(-2_000, chunks[0].microvolts[0])
    }

    @Test
    fun `a sample past the 16-bit range is clipped, never taken for a missing one`() {
        val (_, chunks) = WearLinkEcg.of(start, 500, floatArrayOf(-40f, 40f), null)
        assertEquals(listOf(-32_767, 32_767), WearLinkEcg.parseChunk(WearLinkEcg.format(chunks.single()))?.microvolts)
    }

    @Test
    fun `malformed lines are refused`() {
        assertNull(WearLinkEcg.parseRecording("EC 0 500 15000 62 REGULAR 41 1"))
        assertNull(WearLinkEcg.parseRecording("EC 1796640000000 0 15000 62 REGULAR 41 1"))
        assertNull(WearLinkEcg.parseRecording("EC 1796640000000 500"))
        assertNull(WearLinkEcg.parseChunk("ET 1796640000000 1796640000000 500 !!!"))
        assertNull("a chunk before its recording", WearLinkEcg.parseChunk("ET 1796640000000 1796640000250 500 AAA="))
        assertNull("an odd byte count", WearLinkEcg.parseChunk("ET 1796640000000 1796640000000 500 AAAA"))
    }
}
