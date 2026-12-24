package tech.mmarca.openwatch.devices.huawei

import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A band's stress measuring and the rhythm test that calibrates it. */
class HuaweiStressTest {

    private val calibration = HuaweiStressCalibration(42, List(12) { 0.25f * (it + 1) }, 1_766_150_000)

    @Test
    fun `stress goes on with the score, the twelve figures as big-endian floats and the time, and off with a flag alone`() {
        val on = HuaweiStress.on(calibration)

        assertTrue(on.isOf(0x20, 0x09))
        assertEquals(1, on.body.byte(0x01))
        assertEquals(42, on.body.byte(0x02))
        val figures = on.body.bytes(0x03)!!
        assertEquals(48, figures.size)
        // 0.25f is 3E800000, 3.0f is 40400000.
        assertEquals("3E800000", figures.copyOfRange(0, 4).huaweiHex())
        assertEquals("40400000", figures.copyOfRange(44, 48).huaweiHex())
        assertEquals(1_766_150_000, on.body.int(0x04))

        val off = HuaweiStress.off()
        assertTrue(off.isOf(0x20, 0x09))
        assertEquals(2, off.body.byte(0x01))
        assertEquals(1, off.body.entries.size)
    }

    @Test
    fun `a calibration survives the store with every figure's bits, and unreadable text is none`() {
        val kept = HuaweiStressCalibration(42, List(12) { 1f / (it + 3) }, 1_766_150_000)

        val read = HuaweiStressCalibration.decode(kept.encode())!!

        assertEquals(42, read.score)
        assertEquals(1_766_150_000L, read.endEpochSecond)
        assertEquals(kept.features.map { it.toRawBits() }, read.features.map { it.toRawBits() })
        assertNull(HuaweiStressCalibration.decode(null))
        assertNull(HuaweiStressCalibration.decode("42|1766150000|1,2,3"))
        assertNull(HuaweiStressCalibration.decode("0|1766150000|" + List(12) { "1" }.joinToString(",")))
        assertNull(HuaweiStressCalibration.decode("x"))
    }

    @Test
    fun `the rhythm test starts with 3 and stops with 4, and its beats come as an interval and a signal quality`() {
        assertEquals(3, HuaweiStress.rhythmTest(start = true).byte(0x01))
        assertEquals(4, HuaweiStress.rhythmTest(start = false).byte(0x01))

        val beats = HuaweiStress.beats(
            huaweiTlv {
                child(0x82) {
                    child(0x83) { short(0x04, 812); byte(0x05, 100) }
                    // No signal at all: left out.
                    child(0x83) { short(0x04, 0); byte(0x05, 0) }
                    child(0x83) { short(0x04, 1_020); byte(0x05, 60) }
                }
            },
        )

        assertEquals(listOf(812 to 100, 1_020 to 60), beats.map { it.intervalMillis to it.quality })
        assertTrue(HuaweiStress.beats(huaweiTlv { byte(0x01, 1) }).isEmpty())
    }

    @Test
    fun `a minute of steady beats gives a calibration of twelve figures, the last two zero, and too few give none`() {
        val beats = steadyBeats()

        val calibration = HuaweiStress.calibration(beats, seconds = 60, endEpochSecond = 1_766_150_000)

        assertNotNull(calibration)
        assertEquals(12, calibration!!.features.size)
        assertEquals(listOf(0f, 0f), calibration.features.takeLast(2))
        assertTrue(calibration.score in 15..90)
        assertEquals(1_766_150_000L, calibration.endEpochSecond)
        assertNull(HuaweiStress.calibration(beats.take(20), seconds = 60, endEpochSecond = 1))
        // A band that sat loose: no beat with a good signal.
        assertNull(HuaweiStress.calibration(beats.map { HuaweiBeat(it.intervalMillis, 40) }, seconds = 60, endEpochSecond = 1))
    }

    @Test
    fun `a band that reads the mood has it switched with its stress, over DataSync`() {
        val body = HuaweiStress.emotions(on = true)

        assertEquals("hw.watch.health.emotion", body.string(0x02))
        val config = HuaweiDataSync.configs(body).single()
        assertEquals(900_500_028, config.id)
        assertEquals(1, HuaweiTlv.parse(config.data!!).byte(0x01))
        assertEquals(0, HuaweiTlv.parse(HuaweiDataSync.configs(HuaweiStress.emotions(on = false)).single().data!!).byte(0x01))
        assertFalse(HuaweiStress.switchesEmotions(HuaweiCapabilities.NONE))
    }

    private companion object {
        /** About a minute of beats near 75 a minute, breathing in and out, each with a good signal. */
        fun steadyBeats(): List<HuaweiBeat> = (0 until 72).map { HuaweiBeat(800 + (45 * sin(it * 0.55)).roundToInt() + (it * 7) % 11, 100) }
    }
}
