package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLinkDailyTest {

    private val token = WearLinkToken.generate()

    @Test
    fun `a day round-trips, missing values included`() {
        val day = DaySummary(20_401, sleepMinutes = 432, awakeMinutes = 20, remMinutes = 90, lightMinutes = 250, deepMinutes = 72, restingBpm = 52)
        val line = WearLinkDaily.format(day)
        assertEquals("PUT_DAY 20401 432 20 90 250 72 52 - - - - - - - - - - -", line)
        assertEquals(day, WearLinkDaily.parse(line))
        assertEquals(WearLinkProtocol.Request.PutDay(day), WearLinkProtocol.parseRequest(line))
        assertEquals(line, WearLinkProtocol.formatRequest(WearLinkProtocol.Request.PutDay(day)))
    }

    @Test
    fun `a day with an impossible value or too few fields is refused, a longer line is read`() {
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 2000 - - - - - - -"))
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 -5 - - - - - - -"))
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 - - - - - 300 - -"))
        assertNull(WearLinkDaily.parse("PUT_DAY -1 - - - - - - - -"))
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 432 - - - -"))
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 7.5 - - - - - - -"))
        assertEquals(DaySummary(20_401, activeKcal = 300), WearLinkDaily.parse("PUT_DAY 20401 - - - - - - 300 - - - 7 later"))
    }

    @Test
    fun `a day's cardio load round-trips`() {
        val day = DaySummary(20_401, cardioLoad = 84, restingBaselineBpm = 55)
        assertEquals(day, WearLinkDaily.parse(WearLinkDaily.format(day)))
    }

    @Test
    fun `a night's skin temperature variation and the nights its baseline still needs round-trip`() {
        val warmer = DaySummary(20_401, sleepMinutes = 432, skinDelta100 = 34)
        assertEquals("PUT_DAY 20401 432 - - - - - - - 34 - - - - - - - -", WearLinkDaily.format(warmer))
        assertEquals(warmer, WearLinkDaily.parse(WearLinkDaily.format(warmer)))
        val cooler = DaySummary(20_401, skinDelta100 = -120)
        assertEquals(cooler, WearLinkDaily.parse(WearLinkDaily.format(cooler)))
        val building = DaySummary(20_401, skinNightsNeeded = 2)
        assertEquals(building, WearLinkDaily.parse(WearLinkDaily.format(building)))
    }

    @Test
    fun `a phone without the skin fields sends a day the watch still reads, an impossible variation is refused`() {
        assertEquals(DaySummary(20_401, sleepMinutes = 432), WearLinkDaily.parse("PUT_DAY 20401 432 - - - - - - -"))
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 - - - - - - - - 1500 -"))
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 - - - - - - - - - -1"))
    }

    @Test
    fun `the night's span and its start and end round-trip, an older phone sends none, an impossible clock minute is refused`() {
        val night = DaySummary(20_401, sleepMinutes = 420, bedMinutes = 460, bedStartMinute = 1390, bedEndMinute = 410)
        assertEquals(night, WearLinkDaily.parse(WearLinkDaily.format(night)))
        assertEquals(DaySummary(20_401, sleepMinutes = 420), WearLinkDaily.parse("PUT_DAY 20401 420 - - - - - - - - -"))
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 420 - - - - - - - - - 460 1440 410"))
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 420 - - - - - - - - - 1441 10 410"))
    }

    @Test
    fun `the watch keeps a day the phone puts and answers DAY_OK`() {
        val loopback = Loopback().also { it.trust.tokens[it.phoneAddress] = token }
        val link = loopback.connect()
        val session = (WearLinkClient.hello(link.clientConnection, WearLinkProtocol.Hello(WearLinkProtocol.VERSION, emptySet(), token, "Pixel")) as WearLinkOutcome.Ok).value
        val day = DaySummary(20_401, sleepMinutes = 410, restingBpm = 54, activeKcal = 312, distanceMetres = 4022)

        assertEquals(WearLinkOutcome.Ok(Unit), session.putDay(day))
        assertEquals(mapOf(20_401L to day), loopback.handler.days)
        session.close()
    }

    @Test
    fun `the workouts the total includes are read back, and none is not the same as not known`() {
        for (included in listOf(null, emptyList(), listOf(1_700_000_000L, 1_700_003_600L))) {
            val day = DaySummary(20_401, activeKcal = 300, includedWorkouts = included, walkedUntil = included?.size?.toLong())
            assertEquals(day, WearLinkDaily.parse(WearLinkDaily.format(day)))
        }
    }

    @Test
    fun `a line from a phone that names no workouts reads them as not known`() {
        assertNull(WearLinkDaily.parse("PUT_DAY 20401 - - - - - - 300 - - - - - -")!!.includedWorkouts)
    }

    @Test
    fun `the most workouts still fit a line, and more are sent as not known`() {
        val most = DaySummary(
            20_401, 1440, 1440, 1440, 1440, 1440, 250, 20_000, 500_000, -1000, 30, 1440, 1439, 1439,
            includedWorkouts = List(WearLinkDaily.MAX_INCLUDED_WORKOUTS) { 2_000_000_000L + it },
            walkedUntil = 2_000_000_000L,
        )
        assertTrue(WearLinkDaily.format(most).length <= WearLinkProtocol.MAX_LINE_LENGTH)
        val more = most.copy(includedWorkouts = List(WearLinkDaily.MAX_INCLUDED_WORKOUTS + 1) { it.toLong() })
        assertNull(WearLinkDaily.parse(WearLinkDaily.format(more))!!.includedWorkouts)
    }
}
