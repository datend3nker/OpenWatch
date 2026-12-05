package tech.mmarca.openwatch.wear.vendor.samsung

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.wear.vendor.samsung.SamsungSweatLossSource.Outcome

/** The sweat loss tracker's points, as Health Platform 1.7's code lays them out, and what the source makes of them. */
class SamsungSweatLossTest {

    private fun raw(value: Float, status: Int) = RawPoint(1_794_100_000_000L, intArrayOf(0, status), floatArrayOf(value, 0f))

    private fun point(value: Float, status: Int) = raw(value, status).toSweatLossPoint()

    @Test
    fun `a point carries the estimate at float 0 and the status at int 1`() {
        val point = raw(812.6f, SWEAT_LOSS_OK).toSweatLossPoint()
        assertEquals(812.6f, point.millilitres, 0f)
        assertEquals(SWEAT_LOSS_OK, point.status)

        // A point too short to hold a status is no result.
        assertEquals(SWEAT_LOSS_LIBRARY_ERROR, RawPoint(0L, IntArray(0), FloatArray(0)).toSweatLossPoint().status)
    }

    @Test
    fun `the points before the stop are interim, unless another client's start ended the exercise`() {
        assertEquals(Outcome.Wait, SamsungSweatLossSource.outcomeOf(listOf(point(0f, -1), point(0f, -3)), stopped = false))
        assertEquals(Outcome.Wait, SamsungSweatLossSource.outcomeOf(listOf(point(500f, SWEAT_LOSS_OK)), stopped = false))
        assertEquals(Outcome.Ended, SamsungSweatLossSource.outcomeOf(listOf(point(0f, SWEAT_LOSS_AUTO_ENDED)), stopped = false))
    }

    @Test
    fun `after the stop a plausible point at status 0 is the result, in whole millilitres`() {
        assertEquals(Outcome.Result(813), SamsungSweatLossSource.outcomeOf(listOf(point(0f, -1), point(812.6f, SWEAT_LOSS_OK)), stopped = true))
        assertEquals(Outcome.Wait, SamsungSweatLossSource.outcomeOf(listOf(point(0f, SWEAT_LOSS_OK), point(Float.NaN, SWEAT_LOSS_OK)), stopped = true))
        assertEquals(Outcome.Wait, SamsungSweatLossSource.outcomeOf(listOf(point(0f, -1)), stopped = true))
        assertEquals(Outcome.Ended, SamsungSweatLossSource.outcomeOf(listOf(point(0f, SWEAT_LOSS_LIBRARY_ERROR)), stopped = true))
        assertEquals(Outcome.Ended, SamsungSweatLossSource.outcomeOf(listOf(point(0f, SWEAT_LOSS_AUTO_ENDED)), stopped = true))
    }
}
