package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.openwatch.data.repository.contract.HuaweiPhonePreferences
import tech.mmarca.openwatch.devices.weather.WeatherSnapshot
import tech.mmarca.openwatch.devices.weather.WeatherStore
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The weather on the bands' weather screens, from the weather app's last report
 * ([WeatherStore]): sent when a link is held and after each new report, and when the band asks
 * for it. A band that asks while the phone has no recent report is told there is none.
 */
@Singleton
class HuaweiWeatherRelay @Inject constructor(
    private val weather: WeatherStore,
    private val store: HuaweiStore,
    private val preferences: HuaweiPhonePreferences,
) : HuaweiBandListener {

    private val log = HuaweiLog

    /** One push at a time: a band's request while a report goes out would interleave the two. */
    private val pushing = Mutex()

    override fun handles(packet: HuaweiPacket): Boolean = packet.isOf(HuaweiWeather.SERVICE, HuaweiWeather.BAND_ASKS)

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        if (!HuaweiWeather.asksForWeather(packet.tlv())) {
            link.send(HuaweiWeather.SERVICE, HuaweiWeather.BAND_ASKS, HuaweiWeather.acknowledged())
            return
        }
        val push = HuaweiWeatherPush(link, store.capabilities(device.id), log::log)
        val report = report()
        if (report == null) {
            pushing.withLock { push.sendNone() }
            log.log("weather asked for, none to send")
        } else {
            send(push, report)
        }
    }

    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        val push = HuaweiWeatherPush(link, store.capabilities(device.id), log::log)
        if (!push.available) return
        weather.saves.collect {
            report()?.let { send(push, it) }
        }
    }

    private suspend fun send(push: HuaweiWeatherPush, report: HuaweiWeatherReport) {
        val taken = pushing.withLock { push.send(report, SOURCE) }
        // Counts only: the place and the temperatures are the wearer's.
        log.log(if (taken) "weather sent (${report.hours.size}h/${report.days.size}d)" else "weather not taken")
    }

    private fun report(): HuaweiWeatherReport? =
        weather.freshSnapshot()?.toHuaweiReport(preferences.imperialUnits, ZoneId.systemDefault(), Instant.now())

    private companion object {
        const val SOURCE = "OpenWatch"
    }
}

/**
 * This report as a band takes it: whole degrees Celsius, the band's icons, today first from the
 * report's own figures and then the days the report forecasts. A sunrise or sunset outside its
 * day in [zone] is left out: one there stops the band showing any weather at all.
 */
internal fun WeatherSnapshot.toHuaweiReport(fahrenheit: Boolean, zone: ZoneId, now: Instant): HuaweiWeatherReport {
    val today = now.atZone(zone).toLocalDate()
    val days = buildList {
        add(HuaweiWeatherReport.Day(timestamp, HuaweiWeather.icon(currentConditionCode), todayMaxTempKelvin.celsius(), todayMinTempKelvin.celsius()))
        daily.take(HuaweiWeather.DAYS - 1).forEachIndexed { index, day ->
            val date = today.plusDays(index + 1L)
            add(
                HuaweiWeatherReport.Day(
                    at = timestamp + (index + 1L) * SECONDS_A_DAY,
                    icon = HuaweiWeather.icon(day.conditionCode),
                    highCelsius = day.maxTempKelvin.celsius(),
                    lowCelsius = day.minTempKelvin.celsius(),
                    sunrise = day.sunRise.takeIf { it.isOn(date, zone) } ?: 0,
                    sunset = day.sunSet.takeIf { it.isOn(date, zone) } ?: 0,
                ),
            )
        }
    }
    return HuaweiWeatherReport(
        observedAt = timestamp,
        location = location,
        icon = HuaweiWeather.icon(currentConditionCode),
        currentCelsius = currentTempKelvin.celsius(),
        minCelsius = todayMinTempKelvin.celsius(),
        maxCelsius = todayMaxTempKelvin.celsius(),
        feelsLikeCelsius = feelsLikeTempKelvin.celsius(),
        humidity = currentHumidity,
        windKmh = windSpeedKmh,
        windDegrees = windDirectionDegrees,
        uvIndex = uvIndex,
        fahrenheit = fahrenheit,
        hours = hourly.take(HuaweiWeather.HOURS).map {
            HuaweiWeatherReport.Hour(it.timestamp, HuaweiWeather.icon(it.conditionCode), it.tempKelvin.celsius(), it.precipProbability, it.uvIndex)
        },
        days = days,
    )
}

private const val SECONDS_A_DAY = 86_400L

/** The schema's whole Kelvin as whole Celsius, as the band shows them. */
private fun Int.celsius(): Int = this - 273

private fun Long.isOn(date: LocalDate, zone: ZoneId): Boolean =
    this > 0 && Instant.ofEpochSecond(this).atZone(zone).toLocalDate() == date
