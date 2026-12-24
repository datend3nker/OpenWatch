package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.data.repository.contract.HuaweiPhonePreferences
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.devices.weather.WeatherSnapshot
import tech.mmarca.openwatch.devices.weather.WeatherStore
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** The weather app's report on a band's weather screen, over the held link. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiWeatherRelayTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio().apply { configure = { it.answerWeather() } }
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val weather = WeatherStore(FakeSharedPreferences())
    private val relay = HuaweiWeatherRelay(weather, store, object : HuaweiPhonePreferences {
        override val imperialUnits = true
    })

    private val zone = ZoneId.of("Europe/Madrid")
    private val now = Instant.parse("2026-12-18T09:00:00Z")
    private val snapshot = WeatherSnapshot(
        timestamp = now.epochSecond,
        location = "Here",
        currentTempKelvin = 270,
        todayMinTempKelvin = 268,
        todayMaxTempKelvin = 277,
        currentConditionCode = 600,
        currentHumidity = 90,
        windSpeedKmh = 10.0,
        windDirectionDegrees = 180,
        uvIndex = 0.4,
        precipProbability = 70,
        dewPointKelvin = 266,
        feelsLikeTempKelvin = 265,
        latitude = 0.0,
        longitude = 0.0,
        hourly = List(3) { WeatherSnapshot.HourlyForecast(now.epochSecond + it * 3600, 271 + it, 601, 90, 9.0, 170, 0.0, 80) },
        daily = listOf(
            // Tomorrow's sun, then one a forecast put a day off.
            WeatherSnapshot.DailyForecast(267, 276, 800, 0, sunRise = 1_797_665_400, sunSet = 1_797_697_800),
            WeatherSnapshot.DailyForecast(266, 275, 803, 10, sunRise = 1_797_665_400, sunSet = 1_797_697_800),
        ),
    )

    /** Pairs a band and holds its link with the relay answering it, and returns the band. */
    private suspend fun TestScope.held(): FakeHuaweiBand {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val band = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded).device
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(relay))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return radio.sessions.last().first
    }

    private fun FakeHuaweiBand.sent(commandId: Int) = received.filter { it.isOf(HuaweiWeather.SERVICE, commandId) }

    @Test
    fun `a report becomes whole Celsius and the band's icons, today first, a sun outside its day left out`() {
        val report = snapshot.toHuaweiReport(fahrenheit = true, zone = zone, now = now)

        assertEquals(listOf(-3, -5, 4, -8), listOf(report.currentCelsius, report.minCelsius, report.maxCelsius, report.feelsLikeCelsius))
        assertEquals(HuaweiWeather.icon(600), report.icon)
        assertTrue(report.fahrenheit)
        assertEquals(listOf(-2, -1, 0), report.hours.map { it.celsius })
        assertEquals(listOf(now.epochSecond, now.epochSecond + 86_400, now.epochSecond + 2 * 86_400), report.days.map { it.at })
        assertEquals(listOf(4, 3, 2), report.days.map { it.highCelsius })
        assertEquals(listOf(0L, 1_797_665_400L, 0L), report.days.map { it.sunrise })
    }

    @Test
    fun `a held band is sent the report at once and after each new one`() = runTest {
        weather.save(snapshot.copy(timestamp = Instant.now().epochSecond))
        val band = held()
        runCurrent()

        assertEquals(1, band.sent(HuaweiWeather.CURRENT).size)
        assertEquals(1, band.sent(HuaweiWeather.UNIT).single().tlv().byte(0x01))
        weather.save(snapshot.copy(timestamp = Instant.now().epochSecond), Instant.now().plusSeconds(120))
        runCurrent()

        assertEquals(2, band.sent(HuaweiWeather.CURRENT).size)
        assertEquals(2, band.sent(HuaweiWeather.FORECAST).size)
    }

    @Test
    fun `a band that asks with no report on the phone is told there is none, and its other notes are acknowledged`() = runTest {
        val band = held()
        runCurrent()
        assertTrue(band.sent(HuaweiWeather.CURRENT).isEmpty())

        band.push(HuaweiWeather.SERVICE, HuaweiWeather.BAND_ASKS, huaweiTlv { int(0x7F, 0x186AA) })
        band.push(HuaweiWeather.SERVICE, HuaweiWeather.BAND_ASKS, huaweiTlv { int(0x7F, 0x186A0) })
        runCurrent()

        assertEquals(2, band.sent(HuaweiWeather.ERROR_EXTENDED).single().tlv().child(0x81)!!.byte(0x02))
        assertEquals(0x186A0, band.sent(HuaweiWeather.BAND_ASKS).single().tlv().int(0x01))
    }
}
