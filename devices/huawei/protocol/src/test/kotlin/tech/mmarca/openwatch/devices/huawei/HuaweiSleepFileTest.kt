package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A sleep sequence file: the night's figures by their numbers, and its stages from the right start. */
class HuaweiSleepFileTest {

    private val bed = 1_766_009_400 // 22:10 UTC
    private val asleep = bed + 1200 + 17

    private fun night(valid: Boolean = true) = SleepFiles.Night(
        start = bed,
        end = bed + 8 * 3600,
        figures = listOf(
            SleepFiles.long(HuaweiSleepFile.BED_TIME, bed.toLong()),
            SleepFiles.long(HuaweiSleepFile.FALL_ASLEEP, asleep.toLong()),
            SleepFiles.long(HuaweiSleepFile.WAKEUP, (bed + 7 * 3600).toLong()),
            SleepFiles.long(HuaweiSleepFile.RISING, (bed + 7 * 3600 + 600).toLong()),
            SleepFiles.int(HuaweiSleepFile.VALID_DATA, if (valid) 1 else -1),
            SleepFiles.int(HuaweiSleepFile.SLEEP_SCORE, 82),
            SleepFiles.int(HuaweiSleepFile.EFFICIENCY, 91),
            SleepFiles.int(HuaweiSleepFile.MIN_HEART_RATE, 48),
            SleepFiles.int(HuaweiSleepFile.AVERAGE_BREATH, 14),
            SleepFiles.double(HuaweiSleepFile.MIN_SPO2, 92.0),
            // The band's "no value": -1.0f written as four bytes of a whole number.
            SleepFiles.Figure(HuaweiSleepFile.MAX_SPO2, 1, byteArrayOf(0xBF.toByte(), 0x80.toByte(), 0, 0)),
            SleepFiles.int(HuaweiSleepFile.RDI, 3),
        ),
        runs = listOf(1200 to 4, 3600 to 1, 1800 to 3, 1500 to 2, 59 to 1, 0 to 1, 600 to 9, 300 to 4),
    )

    @Test
    fun `a night's figures are read by their numbers, a missing one left out`() {
        val read = HuaweiSleepFile.nights(SleepFiles.file(listOf(night())), bedTimeFirst = true).single()

        assertEquals(bed.toLong(), read.recordStart)
        assertEquals(bed.toLong(), read.bedTime)
        assertEquals(asleep.toLong(), read.fallAsleepTime)
        assertEquals(82, read.sleepScore)
        assertEquals(91, read.sleepEfficiency)
        assertEquals(48, read.minHeartRate)
        assertEquals(14, read.averageBreathRate)
        assertEquals(92.0, read.minOxygenSaturation!!, 0.0)
        assertNull(read.maxOxygenSaturation)
        assertEquals(3, read.disturbanceIndex)
    }

    @Test
    fun `the stages run from bed time, a whole minute at a time, runs that do not read skipped`() {
        val spans = HuaweiSleepFile.nights(SleepFiles.file(listOf(night())), bedTimeFirst = true).single().spans

        assertEquals(listOf(HuaweiSleepStage.AWAKE, HuaweiSleepStage.LIGHT, HuaweiSleepStage.DEEP, HuaweiSleepStage.REM, HuaweiSleepStage.AWAKE), spans.map { it.stage })
        assertEquals(listOf(20, 60, 30, 25, 5), spans.map { it.minutes })
        assertEquals(bed.toLong(), spans.first().startEpochSecond)
        assertEquals(bed + 1200L, spans[1].startEpochSecond)
    }

    @Test
    fun `without the bed time, or for a summary marked invalid, the stages run from falling asleep`() {
        val withoutBed = HuaweiSleepFile.nights(SleepFiles.file(listOf(night())), bedTimeFirst = false).single()
        val invalid = HuaweiSleepFile.nights(SleepFiles.file(listOf(night(valid = false))), bedTimeFirst = true).single()

        // Falling asleep, to the minute.
        assertEquals((asleep / 60 * 60).toLong(), withoutBed.spans.first().startEpochSecond)
        assertEquals((asleep / 60 * 60).toLong(), invalid.spans.first().startEpochSecond)
        assertNull(invalid.sleepScore)
        assertNull(invalid.bedTime)
    }

    @Test
    fun `a nap is a record staged as one, and a file of another kind is none`() {
        val nap = SleepFiles.Night(bed, bed + 1800, listOf(SleepFiles.long(HuaweiSleepFile.FALL_ASLEEP, bed.toLong())), listOf(1800 to 5))

        assertTrue(HuaweiSleepFile.nights(SleepFiles.file(listOf(nap)), bedTimeFirst = true).single().isNap)
        assertTrue(HuaweiSleepFile.nights(SleepFiles.file(listOf(night()), fileType = 2), bedTimeFirst = true).isEmpty())
        assertTrue(HuaweiSleepFile.nights(ByteArray(10), bedTimeFirst = true).isEmpty())
    }
}
