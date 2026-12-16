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
        assertEquals("the trace is scaled around its median", -1_463, chunks[0].microvolts[0])
    }

    @Test
    fun `a trace on the watch's offset and scale is kept around zero, a millivolt and a half at its peaks`() {
        // The Samsung platform's samples: a swing of about 12 on an offset of about 190, as recorded.
        val raw = FloatArray(1_000) { 190f + if (it % 100 == 50) 12f else (it % 7) * 0.2f }
        val (_, chunks) = WearLinkEcg.of(start, 500, raw, null)
        val kept = chunks.flatMap { it.microvolts }.filterNotNull()

        assertTrue("no sample is clipped", kept.none { it == 32_767 || it == -32_767 })
        assertEquals("the beats reach a millivolt and a half", 1_500, kept.max())
        assertTrue("the baseline sits near zero", kept.sorted()[kept.size / 2] in -50..50)
    }

    @Test
    fun `a drifting trace is flattened and its beats scaled to a typical height`() {
        // 500 Hz, 6 s: a rising drift of 40 units and a beat of 1 unit each second.
        val raw = FloatArray(3_000) { it * 40f / 3_000 + if (it % 500 == 250) 1f else 0f }
        val flat = WearLinkEcg.flattened(raw, 500)

        assertEquals(3_000, flat.size)
        assertEquals("the beats stand at the typical height", 1.2f, flat.drop(600).take(1_800).max(), 0.15f)
        assertTrue("the drift is gone", flat.drop(600).take(1_800).filterIndexed { i, _ -> (i + 600) % 500 != 250 }.all { kotlin.math.abs(it) < 0.2f })
    }

    @Test
    fun `flattening keeps missing samples missing and leaves a flat trace alone`() {
        val raw = FloatArray(1_000) { if (it == 7) Float.NaN else 3f }
        val flat = WearLinkEcg.flattened(raw, 500)

        assertTrue(flat[7].isNaN())
        assertTrue(flat.filterNot { it.isNaN() }.all { it == 0f })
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
