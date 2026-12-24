package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A band's ECG file, as the layout reads: a header, then each recording with its trace. */
class HuaweiEcgFileTest {

    private val now = 1_766_100_000L

    @Test
    fun `each recording is read with its span, rate and trace, its values in millionths of a millivolt`() {
        val first = HuaweiEcgReading(1_766_000_000, 1_766_000_030, 72, FloatArray(15_000) { if (it % 400 == 0) 1_200_000f else -50_000f })
        val second = HuaweiEcgReading(1_766_050_000, 1_766_050_002, 0, floatArrayOf(Float.NaN, 2_000_000f, 3f, 4f))

        val read = HuaweiEcgFile.parse(EcgFiles.file(listOf(first, second), trailing = 0), now)

        assertEquals(2, read.size)
        assertEquals(500, read[0].sampleRateHz)
        assertEquals(72, read[0].averageHeartRate)
        assertEquals(1.2f, read[0].millivolts()[0], 1e-6f)
        assertEquals(-0.05f, read[0].millivolts()[1], 1e-6f)
        // A sample that does not read is taken as zero.
        assertArrayEquals(floatArrayOf(0f, 2_000_000f, 3f, 4f), read[1].samples, 0f)
        assertEquals(2, read[1].sampleRateHz)
    }

    @Test
    fun `a recording from the future ends the reading, and another version or a short file reads as none`() {
        val kept = HuaweiEcgReading(1_766_000_000, 1_766_000_001, 60, FloatArray(500))
        val future = HuaweiEcgReading(now + 10, now + 40, 60, FloatArray(500))

        assertEquals(listOf(1_766_000_000L), HuaweiEcgFile.parse(EcgFiles.file(listOf(kept, future, kept)), now).map { it.startEpochSecond })
        assertTrue(HuaweiEcgFile.parse(EcgFiles.file(listOf(kept), version = 1), now).isEmpty())
        assertTrue(HuaweiEcgFile.parse(ByteArray(20), now).isEmpty())
        // Bytes past the last whole sample are passed over.
        assertEquals(2, HuaweiEcgFile.parse(EcgFiles.file(listOf(kept, kept), trailing = 3), now).size)
    }

    @Test
    fun `only a band with the newer ability keeps ECGs`() {
        val withEcg = Band11.EXPAND.copyOf().also { it[13] = (it[13].toInt() or 0x04).toByte() }
        assertFalse(HuaweiEcgFile.available(Band11.CAPABILITIES))
        assertTrue(HuaweiEcgFile.available(HuaweiCapabilities(Band11.COMMANDS, withEcg, Band11.FILE_BITS)))
    }
}
