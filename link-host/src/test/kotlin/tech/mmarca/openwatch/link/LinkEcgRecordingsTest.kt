package tech.mmarca.openwatch.link

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openlink.OpenLinkEcgRecording
import tech.mmarca.openwatch.data.local.wearos.EcgRecordingEntity
import tech.mmarca.openwatch.data.local.wearos.EcgTraceChunkEntity

class LinkEcgRecordingsTest {

    private fun bytes(vararg microvolts: Short): ByteArray =
        ByteBuffer.allocate(microvolts.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { microvolts.forEach(::putShort) }.array()

    @Test
    fun `a recording's trace is laid out from its chunks, a sample no chunk holds missing, oldest recording first`() {
        val later = EcgRecordingEntity("w1", 10_000, 4, 4, null, "FLUTTER", null, null)
        val first = EcgRecordingEntity("w1", 1_000, 4, 6, 62, "REGULAR", 41, true)
        val chunks = listOf(
            // At 4 Hz a chunk 500 ms in starts at the third sample; the one for 0 ms never came.
            EcgTraceChunkEntity("w1", 1_500, 1_000, bytes(3, -4)),
            EcgTraceChunkEntity("w1", 10_000, 10_000, bytes(7, 8, 9, 10)),
            EcgTraceChunkEntity("w2", 1_000, 1_000, bytes(99)),
        )

        val answer = linkEcgRecordings(listOf(later, first), chunks, nowMillis = WEEK_LATER)

        assertEquals(listOf(1_000L, 10_000L), answer.map { it.startMillis })
        val m = OpenLinkEcgRecording.MISSING
        assertArrayEquals(shortArrayOf(m, m, 3, -4, m, m), answer[0].microvolts)
        assertEquals(OpenLinkEcgRecording.RHYTHM_REGULAR, answer[0].rhythm)
        assertEquals(62, answer[0].bpm)
        assertArrayEquals(shortArrayOf(7, 8, 9, 10), answer[1].microvolts)
        assertNull("a rhythm the link does not know is none", answer[1].rhythm)
    }

    @Test
    fun `a young recording whose trace is not all here is held back, and every one after it, until the trace comes`() {
        val young = EcgRecordingEntity("w1", 1_000, 4, 4, 60, "REGULAR", null, null)
        val after = EcgRecordingEntity("w2", 2_000, 4, 2, 61, "REGULAR", null, null)
        val before = EcgRecordingEntity("w2", 500, 4, 2, 59, "REGULAR", null, null)
        val chunks = listOf(
            EcgTraceChunkEntity("w2", 500, 500, bytes(1, 2)),
            EcgTraceChunkEntity("w1", 1_000, 1_000, bytes(3, 4)),
            EcgTraceChunkEntity("w2", 2_000, 2_000, bytes(5, 6)),
        )
        val all = listOf(young, after, before)

        assertEquals(listOf(500L), linkEcgRecordings(all, chunks, nowMillis = 3_000).map { it.startMillis })

        val complete = chunks + EcgTraceChunkEntity("w1", 1_500, 1_000, bytes(7, 8))
        assertEquals(listOf(500L, 1_000L, 2_000L), linkEcgRecordings(all, complete, nowMillis = 3_000).map { it.startMillis })
        assertEquals("a week on, it is answered as it is", 3, linkEcgRecordings(all, chunks, nowMillis = WEEK_LATER).size)
    }

    private companion object {
        const val WEEK_LATER = 8L * 24 * 60 * 60 * 1_000
    }
}
