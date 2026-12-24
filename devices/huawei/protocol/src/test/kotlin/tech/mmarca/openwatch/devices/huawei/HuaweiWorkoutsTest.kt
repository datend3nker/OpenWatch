package tech.mmarca.openwatch.devices.huawei

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band's workouts: listed (halving a range the band will not list), summed up and sampled. */
class HuaweiWorkoutsTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    private val run = FakeWorkout(
        number = 7, start = 1_766_000_000, end = 1_766_001_800, type = 1, kilocalories = 310, distanceMeters = 5021, steps = 5400,
        samples = listOf(Triple(120, 28, 160), Triple(130, 30, 165), Triple(140, 31, 170), Triple(150, 33, 172), Triple(155, 32, 171)),
    )

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiWorkouts) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, null, true).run()
        body(HuaweiWorkouts(link))
    }

    @Test
    fun `a sample's fields are named by its block's bitmap`() {
        // Heart rate, speed, step rate, altitude (bits 0, 1, 2, 5).
        val header = "0007" + "0000" + "69432E80" + "05" + "0002" + "08" + "0027"
        val data = "78" + "001C" + "A0" + "000004D2" + "FF" + "FFFF" + "00" + "FFFFFFF6"

        val samples = HuaweiWorkouts.block(header.huaweiHexBytes(), data.huaweiHexBytes(), innerBitmap = 0, innerLength = 0)

        assertEquals(listOf(0x69432E80L, 0x69432E85L), samples.map { it.epochSecond })
        assertEquals(120, samples[0].heartRate)
        assertEquals(2.8, samples[0].metersPerSecond!!, 1e-9)
        assertEquals(160, samples[0].stepRate)
        assertEquals(123.4, samples[0].altitudeMeters!!, 1e-9)
        assertNull(samples[1].heartRate)
        assertNull(samples[1].metersPerSecond)
        assertNull(samples[1].stepRate)
        assertEquals(-1.0, samples[1].altitudeMeters!!, 1e-9)
    }

    @Test
    fun `a ride's cadence comes from the inner block`() {
        // Heart rate and the inner block, which holds the ride's cadence (inner bit 11) alone.
        val header = "0001" + "0000" + "00000064" + "01" + "0001" + "02" + "0041"
        val samples = HuaweiWorkouts.block(header.huaweiHexBytes(), "8C5A".huaweiHexBytes(), innerBitmap = 1 shl 11, innerLength = 1)

        assertEquals(140, samples.single().heartRate)
        assertEquals(90, samples.single().rideCadence)
    }

    @Test
    fun `a block whose length does not match its fields is refused`() {
        val header = "0001" + "0000" + "00000064" + "01" + "0002" + "01" + "0001"
        assertThrows(HuaweiProtocolException::class.java) { HuaweiWorkouts.block(header.huaweiHexBytes(), "78".huaweiHexBytes(), 0, 0) }
    }

    @Test
    fun `a workout is listed, summed up and its samples fetched block by block`() = runTest {
        val band = FakeHuaweiBand().apply { answerWorkouts(listOf(run)) }

        val (listed, totals, samples) = session(band) { workouts ->
            val listed = workouts.list(1_765_000_000, 1_767_000_000)
            val totals = workouts.totals(7)!!
            Triple(listed, totals, (0 until listed.single().sampleBlocks).flatMap { workouts.samples(7, it, workouts.countsStepsNewWay()) })
        }

        assertEquals(listOf(7), listed.map { it.number })
        assertEquals(2, listed.single().sampleBlocks)
        assertEquals(1, totals.type)
        assertEquals(310, totals.kilocalories)
        assertEquals(5021, totals.distanceMeters)
        assertEquals(12.5, totals.elevationGainMeters!!, 1e-9)
        assertEquals(90, totals.minHeartRate)
        assertEquals(160, totals.maxHeartRate)
        assertEquals(1800, totals.activeSeconds)
        assertTrue(totals.vo2Max!! in 44.0..46.0)
        assertEquals(listOf(120, 130, 140, 150, 155), samples.map { it.heartRate })
        assertEquals(run.start + 20, samples.last().epochSecond)
        // The band said it counts steps the newer way: every sample request says so too.
        assertTrue(band.received.filter { it.isOf(0x17, 0x0A) }.all { it.tlv().child(0x81)!!.byte(0x06) == 1 })
    }

    @Test
    fun `a swim's laps come in metres, each with its stroke, the yards' copy left out`() = runTest {
        val band = FakeHuaweiBand().apply {
            commands[0x17 to 0x0E] = { asked ->
                val segment = asked.child(0x81)!!.int(0x08)!!
                huaweiTlv {
                    child(0x81) {
                        short(0x02, 7)
                        short(0x08, segment)
                        for ((unit, distance) in listOf(0 to 25, 1 to 27)) {
                            child(0x83) {
                                short(0x04, distance)
                                byte(0x05, unit)
                                int(0x06, 160)
                                short(0x09, segment)
                                byte(0x0A, if (segment == 0) 1 else 4)
                                short(0x0B, 18)
                                short(0x0C, 52)
                                int(0x0D, 34)
                            }
                        }
                    }
                }
            }
        }

        val laps = session(band) { workouts -> (0 until 2).flatMap { workouts.swimLaps(7, it) } }

        assertEquals(listOf(25, 25), laps.map { it.distanceMeters })
        assertEquals(listOf(1, 4), laps.map { it.stroke })
        assertEquals(listOf(18, 18), laps.map { it.strokes })
        assertEquals(listOf(34, 34), laps.map { it.seconds })
    }

    @Test
    fun `a range the band will not list is asked in halves`() = runTest {
        val second = FakeWorkout(9, 1_766_500_000, 1_766_501_000, 2, 80, 1200, 1500, emptyList())
        val band = FakeHuaweiBand().apply { answerWorkouts(listOf(run, second), maxListSpan = 600_000) }

        val listed = session(band) { it.list(1_765_800_000, 1_766_800_000) }

        assertEquals(listOf(7, 9), listed.map { it.number })
        assertTrue(band.received.count { it.isOf(0x17, 0x07) } > 2)
    }

    @Test
    fun `a band that refuses every range, as one with no workouts does, lists none`() = runTest {
        val band = FakeHuaweiBand().apply { commands[0x17 to 0x07] = { huaweiTlv { int(0x7F, 100_004) } } }

        val listed = session(band) { it.list(1_765_800_000, 1_766_800_000) }

        assertTrue(listed.isEmpty())
    }
}
