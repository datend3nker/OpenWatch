package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HuaweiStressFileTest {

    @Test
    fun `each record of a version-3 file is a reading, one with no time or score skipped`() {
        val file = StressFiles.file(
            listOf(
                HuaweiStressReading(1_000, 2_800, 35, 2),
                HuaweiStressReading(0, 2_800, 40, 2),
                HuaweiStressReading(3_000, 4_800, 0, 1),
                HuaweiStressReading(5_000, 6_800, 81, 4),
            ),
        )

        val readings = HuaweiStressFile.readings(file + ByteArray(10))

        assertEquals(listOf(35, 81), readings.map { it.score })
        assertEquals(listOf(2, 4), readings.map { it.level })
        assertEquals(1_000L, readings.first().startEpochSecond)
        assertEquals(2_800L, readings.first().endEpochSecond)
    }

    @Test
    fun `a reading carries the twelve figures behind its score, and is what the band's measuring can be started from again`() {
        val figures = List(12) { 1.5f + it }
        val file = StressFiles.file(listOf(HuaweiStressReading(1_000, 2_800, 35, 2, figures)))

        val reading = HuaweiStressFile.readings(file).single()

        assertEquals(figures, reading.features)
        val calibration = reading.calibration()!!
        assertEquals(35, calibration.score)
        assertEquals(2_800L, calibration.endEpochSecond)
        assertEquals(figures, calibration.features)
    }

    @Test
    fun `a file of another version, or too short for its header, has no readings`() {
        assertTrue(HuaweiStressFile.readings(StressFiles.file(listOf(HuaweiStressReading(1, 2, 3, 1)), version = 2)).isEmpty())
        assertTrue(HuaweiStressFile.readings(ByteArray(20)).isEmpty())
    }
}
