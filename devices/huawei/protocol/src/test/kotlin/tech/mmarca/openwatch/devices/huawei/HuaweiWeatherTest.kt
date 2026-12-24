package tech.mmarca.openwatch.devices.huawei

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The weather as a band's weather screen is sent it, and the order it is asked in. */
class HuaweiWeatherTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    private val report = HuaweiWeatherReport(
        observedAt = 1_766_000_000,
        location = "Here",
        icon = HuaweiWeather.icon(801),
        currentCelsius = -3,
        minCelsius = -5,
        maxCelsius = 4,
        feelsLikeCelsius = -7,
        humidity = 81,
        windKmh = 14.6,
        windDegrees = 90,
        uvIndex = 1.6,
        fahrenheit = false,
        hours = List(30) { HuaweiWeatherReport.Hour(1_766_000_000L + it * 3600, HuaweiWeather.icon(500), it - 3, 40, 0.0) },
        days = List(10) { HuaweiWeatherReport.Day(1_766_000_000L + it * 86_400, HuaweiWeather.icon(800), 5, -2, sunrise = if (it == 0) 0 else 1_766_030_000L) },
    )

    private val everything = HuaweiWeatherSupport(
        wind = true, temperatureRange = true, location = true, currentTemperature = true, unit = true,
        time = true, source = true, icon = true, sunRiseSet = true, uvIndex = true, extendedHours = true,
    )

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiLink) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
        body(link)
    }

    @Test
    fun `conditions map to the band's icons, the exact codes before their groups`() {
        assertEquals(0x00, HuaweiWeather.icon(800))
        assertEquals(0x02, HuaweiWeather.icon(804))
        assertEquals(0x0A, HuaweiWeather.icon(503))
        assertEquals(0x08, HuaweiWeather.icon(520))
        assertEquals(0x04, HuaweiWeather.icon(211))
        assertEquals(0x35, HuaweiWeather.icon(721))
        assertEquals(0x63, HuaweiWeather.icon(900))
    }

    @Test
    fun `the wind is its Beaufort force with one of eight directions above it`() {
        assertEquals(3 or (2 shl 8), HuaweiWeather.wind(14.6, 90))
        assertEquals(0 or (8 shl 8), HuaweiWeather.wind(0.5, 0))
        assertEquals(12 or (8 shl 8), HuaweiWeather.wind(130.0, 350))
        assertEquals(4, HuaweiWeather.wind(25.0, -1))
    }

    @Test
    fun `the weather now carries only what the screen shows`() {
        val all = HuaweiWeather.current(report, everything, "OpenWatch")

        assertEquals(0x01, all.child(0x81)!!.byte(0x02))
        assertEquals(3 or (2 shl 8), all.child(0x81)!!.int(0x03))
        assertEquals(listOf(-5, 4), listOf(0x06, 0x07).map { all.child(0x85)!!.bytes(it)!!.single().toInt() })
        assertEquals("Here", all.string(0x08))
        assertEquals(-3, all.bytes(0x09)!!.single().toInt())
        assertEquals(0, all.byte(0x0A))
        assertEquals(1_766_000_000, all.int(0x0C))
        assertEquals("OpenWatch", all.string(0x0E))
        assertEquals(2, all.byte(0x0F))
        assertEquals(81, all.byte(0x10))
        assertEquals(15, all.int(0x11))
        assertEquals(-7, all.int(0x12))

        val bare = HuaweiWeather.current(report, HuaweiWeatherSupport(currentTemperature = true), "OpenWatch")
        assertEquals(listOf(0x09), bare.entries.map { it.tag })
    }

    @Test
    fun `the forecast is cut to a day of hours and eight days, a sunrise of none left out`() {
        val forecast = HuaweiWeather.forecast(report, everything)

        val hours = forecast.child(0x81)!!.children(0x82)
        assertEquals(24, hours.size)
        assertEquals(listOf(0x03, 0x04, 0x05, 0x06, 0x07), hours[0].entries.map { it.tag })
        val days = forecast.child(0x90)!!.children(0x91)
        assertEquals(8, days.size)
        assertNull(days[0].bytes(0x16))
        assertEquals(1_766_030_000, days[1].int(0x16))
        assertEquals(listOf(0x03), HuaweiWeather.forecast(report, HuaweiWeatherSupport()).child(0x81)!!.children(0x82)[0].entries.map { it.tag })
    }

    @Test
    fun `a push opens the screen, asks what it shows, then sends the weather and the forecast`() = runTest {
        val band = FakeHuaweiBand().apply { answerWeather() }

        val taken = session(band) { HuaweiWeatherPush(it, Band11.CAPABILITIES).send(report, "OpenWatch") }

        assertTrue(taken)
        val weather = band.received.filter { it.serviceId == HuaweiWeather.SERVICE }
        assertEquals(listOf(0x09, 0x05, 0x02, 0x06, 0x0A, 0x01, 0x08), weather.map { it.commandId })
        // The forecast is longer than a frame: the band read it whole.
        assertEquals(24, weather.last().tlv().child(0x81)!!.children(0x82).size)
    }

    @Test
    fun `a band that will not open its screen, or has none, is sent nothing more`() = runTest {
        val refusing = FakeHuaweiBand().apply { answerWeather(opens = false) }
        assertFalse(session(refusing) { HuaweiWeatherPush(it, Band11.CAPABILITIES).send(report, "OpenWatch") })
        assertEquals(listOf(0x09), refusing.received.filter { it.serviceId == HuaweiWeather.SERVICE }.map { it.commandId })

        val without = FakeHuaweiBand()
        assertFalse(session(without) { HuaweiWeatherPush(it, HuaweiCapabilities.NONE).send(report, "OpenWatch") })
        assertTrue(without.received.none { it.serviceId == HuaweiWeather.SERVICE })
    }

    @Test
    fun `a band that asks is told there is no weather, in the form it takes`() = runTest {
        val band = FakeHuaweiBand()

        session(band) { HuaweiWeatherPush(it, Band11.CAPABILITIES).sendNone() }

        val told = band.received.single { it.serviceId == HuaweiWeather.SERVICE }
        assertEquals(HuaweiWeather.ERROR_EXTENDED, told.commandId)
        assertEquals(2, told.tlv().child(0x81)!!.byte(0x02))
        assertTrue(HuaweiWeather.asksForWeather(huaweiTlv { int(0x7F, 0x186AA) }))
        assertFalse(HuaweiWeather.asksForWeather(huaweiTlv { int(0x7F, 0x186A0) }))
    }
}
