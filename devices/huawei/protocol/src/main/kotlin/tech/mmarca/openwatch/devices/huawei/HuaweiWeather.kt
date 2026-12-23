package tech.mmarca.openwatch.devices.huawei

import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What a band's weather screen takes, as it answers when asked: each figure it shows, or not. */
public data class HuaweiWeatherSupport(
    val wind: Boolean = false,
    val temperatureRange: Boolean = false,
    val location: Boolean = false,
    val currentTemperature: Boolean = false,
    val unit: Boolean = false,
    val time: Boolean = false,
    val source: Boolean = false,
    val icon: Boolean = false,
    val sunRiseSet: Boolean = false,
    val uvIndex: Boolean = false,
    /** Humidity, wind speed and the felt temperature now, and the rain chance and UV index each hour. */
    val extendedHours: Boolean = false,
)

/**
 * A weather report in the band's terms: whole degrees Celsius (the band converts for a
 * Fahrenheit [HuaweiWeatherReport.fahrenheit] screen), unix seconds, and its own icon numbers
 * ([HuaweiWeather.icon]).
 */
public class HuaweiWeatherReport(
    public val observedAt: Long,
    public val location: String,
    public val icon: Int,
    public val currentCelsius: Int,
    public val minCelsius: Int,
    public val maxCelsius: Int,
    public val feelsLikeCelsius: Int,
    public val humidity: Int,
    public val windKmh: Double,
    public val windDegrees: Int,
    public val uvIndex: Double,
    public val fahrenheit: Boolean,
    public val hours: List<Hour> = emptyList(),
    /** Today first, then the days after. */
    public val days: List<Day> = emptyList(),
) {
    public class Hour(
        public val at: Long,
        public val icon: Int,
        public val celsius: Int,
        public val precipitationChance: Int,
        public val uvIndex: Double,
    )

    /** A day; a [sunrise] or [sunset] of 0 is left out, as a time outside the day stops the band showing any weather. */
    public class Day(
        public val at: Long,
        public val icon: Int,
        public val highCelsius: Int,
        public val lowCelsius: Int,
        public val sunrise: Long = 0,
        public val sunset: Long = 0,
    )
}

/**
 * Sends a band's weather screen a report: opens the screen, asks what it shows, and sends the
 * weather now and the forecast with only that. An answer the band does not give is not waited
 * for past [HuaweiLink.REPLY]; the start's, which some bands never give, past a second.
 */
public class HuaweiWeatherPush(
    private val link: HuaweiLink,
    private val capabilities: HuaweiCapabilities,
    private val log: (String) -> Unit = {},
) {

    /** Whether the band has a weather screen. */
    public val available: Boolean get() = capabilities.supports(HuaweiWeather.SERVICE, HuaweiWeather.CURRENT)

    /** Sends [report], and says whether the band took it: false where it has no weather screen or would not open it. */
    public suspend fun send(report: HuaweiWeatherReport, source: String): Boolean {
        if (!available) return false
        val start = answer(HuaweiWeather.START, HuaweiWeather.start(), START_WAIT)
        if (start != null && !HuaweiWeather.started(start)) return false
        if (has(HuaweiWeather.UNIT)) answer(HuaweiWeather.UNIT, HuaweiWeather.unit(report.fahrenheit))
        val support = link.request(HuaweiWeather.SERVICE, HuaweiWeather.SUPPORT, HuaweiWeather.ask()).tlv()
        val extended = if (has(HuaweiWeather.EXTENDED_SUPPORT)) answer(HuaweiWeather.EXTENDED_SUPPORT, HuaweiWeather.ask()) else null
        val sunMoon = if (has(HuaweiWeather.SUN_MOON)) answer(HuaweiWeather.SUN_MOON, HuaweiWeather.ask()) else null
        val shows = HuaweiWeather.support(support, extended, sunMoon, capabilities)
        // The bits as the band gave them, and what they were read as.
        log("weather screen ${listOf(support, extended, sunMoon).joinToString("/") { it?.bytes(0x01)?.huaweiHex() ?: "-" }}: $shows")
        answer(HuaweiWeather.CURRENT, HuaweiWeather.current(report, shows, source))
        if (has(HuaweiWeather.FORECAST)) answer(HuaweiWeather.FORECAST, HuaweiWeather.forecast(report, shows))
        return true
    }

    /** Tells a band that asked that the phone has no weather to give. */
    public suspend fun sendNone() {
        when {
            has(HuaweiWeather.ERROR_EXTENDED) -> link.send(HuaweiWeather.SERVICE, HuaweiWeather.ERROR_EXTENDED, HuaweiWeather.noWeather(extended = true))
            has(HuaweiWeather.ERROR) -> link.send(HuaweiWeather.SERVICE, HuaweiWeather.ERROR, HuaweiWeather.noWeather(extended = false))
        }
    }

    private fun has(commandId: Int): Boolean = capabilities.supports(HuaweiWeather.SERVICE, commandId)

    private suspend fun answer(commandId: Int, body: HuaweiTlv, wait: Duration = HuaweiLink.REPLY): HuaweiTlv? =
        try {
            link.request(HuaweiWeather.SERVICE, commandId, body, timeout = wait).tlv()
        } catch (_: HuaweiTimeoutException) {
            null
        }

    private companion object {
        val START_WAIT: Duration = 1.seconds
    }
}

/**
 * Service 0x0F, the band's weather screen: the phone opens it (start), asks what it shows
 * (support, extended support, sun and moon), and sends the weather now and the forecast. The
 * band asks for the weather itself (0x04) when its screen opens on stale weather.
 */
public object HuaweiWeather {
    public const val SERVICE: Int = 0x0F
    public const val CURRENT: Int = 0x01
    public const val SUPPORT: Int = 0x02
    public const val BAND_ASKS: Int = 0x04
    public const val UNIT: Int = 0x05
    public const val EXTENDED_SUPPORT: Int = 0x06
    public const val ERROR: Int = 0x07
    public const val FORECAST: Int = 0x08
    public const val START: Int = 0x09
    public const val SUN_MOON: Int = 0x0A
    public const val ERROR_EXTENDED: Int = 0x0C

    /** Expand-capability bits: the UV index now, and the extended figures. */
    public const val UV_INDEX_BIT: Int = 0x2F
    public const val EXTENDED_HOURS_BIT: Int = 0xC0

    public const val HOURS: Int = 24
    public const val DAYS: Int = 8

    private const val RESULT_OK = 0x186A0
    private const val RESULT_OK_ALREADY = 0x186A3
    private const val SEND_WEATHER = 0x186AA
    private const val WEATHER_DISABLED = 2
    private const val UNKNOWN_ICON = 0x63

    public fun start(): HuaweiTlv = huaweiTlv { byte(0x01, 0x03) }

    /** Whether the band opened its weather screen to the phone. */
    public fun started(body: HuaweiTlv): Boolean = body.int(0x7F).let { it == RESULT_OK || it == RESULT_OK_ALREADY }

    /** The question for [SUPPORT], [EXTENDED_SUPPORT] and [SUN_MOON] alike. */
    public fun ask(): HuaweiTlv = huaweiTlv { empty(0x01) }

    public fun unit(fahrenheit: Boolean): HuaweiTlv = huaweiTlv { byte(0x01, if (fahrenheit) 1 else 0) }

    /** What the answers to [SUPPORT], [EXTENDED_SUPPORT] and [SUN_MOON] say, the expand bits read beside them. */
    public fun support(
        support: HuaweiTlv,
        extended: HuaweiTlv?,
        sunMoon: HuaweiTlv?,
        capabilities: HuaweiCapabilities,
    ): HuaweiWeatherSupport {
        val bits = support.lastByte()
        val extendedBits = extended?.lastByte() ?: 0
        return HuaweiWeatherSupport(
            wind = bits and 0x02 != 0,
            temperatureRange = bits and 0x08 != 0,
            location = bits and 0x10 != 0,
            currentTemperature = bits and 0x20 != 0,
            unit = bits and 0x40 != 0,
            time = extendedBits and 0x01 != 0,
            source = extendedBits and 0x02 != 0,
            icon = extendedBits and 0x04 != 0,
            sunRiseSet = (sunMoon?.lastByte() ?: 0) and 0x01 != 0,
            uvIndex = capabilities.expands(UV_INDEX_BIT),
            extendedHours = capabilities.expands(EXTENDED_HOURS_BIT),
        )
    }

    /** The weather now, with only what the band shows. */
    public fun current(report: HuaweiWeatherReport, support: HuaweiWeatherSupport, source: String): HuaweiTlv = huaweiTlv {
        if (support.icon || support.wind) {
            child(0x81) {
                if (support.icon) byte(0x02, report.icon)
                if (support.wind) short(0x03, wind(report.windKmh, report.windDegrees))
            }
        }
        if (support.temperatureRange) {
            child(0x85) {
                byte(0x06, report.minCelsius)
                byte(0x07, report.maxCelsius)
            }
        }
        if (support.location) string(0x08, report.location)
        if (support.currentTemperature) byte(0x09, report.currentCelsius)
        if (support.unit) byte(0x0A, if (report.fahrenheit) 1 else 0)
        if (support.time) int(0x0C, report.observedAt.toInt())
        if (support.source) string(0x0E, source)
        if (support.uvIndex) byte(0x0F, report.uvIndex.roundToInt())
        if (support.extendedHours) {
            byte(0x10, report.humidity)
            int(0x11, report.windKmh.roundToInt())
            int(0x12, report.feelsLikeCelsius)
        }
    }

    /** The coming hours and days, at most [HOURS] and [DAYS]. */
    public fun forecast(report: HuaweiWeatherReport, support: HuaweiWeatherSupport): HuaweiTlv = huaweiTlv {
        val hours = report.hours.take(HOURS)
        if (hours.isNotEmpty()) {
            child(0x81) {
                for (hour in hours) child(0x82) { hour(hour, support) }
            }
        }
        val days = report.days.take(DAYS)
        if (days.isNotEmpty()) {
            child(0x90) {
                for (day in days) child(0x91) { day(day, support) }
            }
        }
    }

    private fun HuaweiTlvBuilder.hour(hour: HuaweiWeatherReport.Hour, support: HuaweiWeatherSupport) {
        int(0x03, hour.at.toInt())
        if (support.icon) byte(0x04, hour.icon)
        if (support.temperatureRange || support.currentTemperature) byte(0x05, hour.celsius)
        if (support.extendedHours) {
            byte(0x06, hour.precipitationChance)
            byte(0x07, hour.uvIndex.roundToInt())
        }
    }

    private fun HuaweiTlvBuilder.day(day: HuaweiWeatherReport.Day, support: HuaweiWeatherSupport) {
        int(0x12, day.at.toInt())
        if (support.icon) byte(0x13, day.icon)
        if (support.temperatureRange) {
            byte(0x14, day.highCelsius)
            byte(0x15, day.lowCelsius)
        }
        if (support.sunRiseSet) {
            if (day.sunrise != 0L) int(0x16, day.sunrise.toInt())
            if (day.sunset != 0L) int(0x17, day.sunset.toInt())
        }
    }

    /** Whether the band's own request asks for the weather (rather than telling the phone something). */
    public fun asksForWeather(body: HuaweiTlv): Boolean = body.int(0x7F) == SEND_WEATHER

    /** The answer to a [BAND_ASKS] that asks for nothing. */
    public fun acknowledged(): HuaweiTlv = huaweiTlv { int(0x01, RESULT_OK) }

    /** "No weather" for a band that asked: the phone has no recent report. [extended] for a band that takes [ERROR_EXTENDED]. */
    public fun noWeather(extended: Boolean): HuaweiTlv =
        if (extended) huaweiTlv { child(0x81) { byte(0x02, WEATHER_DISABLED) } } else huaweiTlv { byte(0x01, WEATHER_DISABLED) }

    /** The band's icon for an OpenWeatherMap condition code, the exact codes first, then their groups. */
    public fun icon(conditionCode: Int): Int = EXACT_ICONS[conditionCode] ?: when (conditionCode) {
        in 200..299 -> THUNDERSTORMS
        in 300..399 -> LIGHT_RAIN
        in 500..599 -> RAIN
        in 600..699 -> SNOW
        else -> UNKNOWN_ICON
    }

    /** The wind as the band takes it: the Beaufort force, and above it one of eight directions, 1 north-east clockwise to 8 north. */
    internal fun wind(kmh: Double, degrees: Int): Int {
        val force = BEAUFORT_KMH.indexOfFirst { kmh < it }.let { if (it < 0) BEAUFORT_KMH.size else it }
        val direction = if (degrees !in 0..360) 0 else ((degrees / 45.0 + 0.5).toInt() % 8).let { if (it == 0) 8 else it }
        return force or (direction shl 8)
    }

    private fun HuaweiTlv.lastByte(): Int = bytes(0x01)?.lastOrNull()?.let { it.toInt() and 0xFF } ?: 0

    private const val SUNNY = 0x00
    private const val CLOUDY = 0x01
    private const val OVERCAST = 0x02
    private const val THUNDERSTORMS = 0x04
    private const val SLEET = 0x06
    private const val LIGHT_RAIN = 0x07
    private const val RAIN = 0x08
    private const val HEAVY_RAIN = 0x09
    private const val RAIN_STORM = 0x0A
    private const val SEVERE_RAIN_STORMS = 0x0C
    private const val LIGHT_SNOW = 0x0E
    private const val SNOW = 0x0F
    private const val HEAVY_SNOW = 0x10
    private const val FOG = 0x12
    private const val FREEZING_RAIN = 0x13
    private const val DUST = 0x1D
    private const val SAND = 0x1E
    private const val HAZY = 0x35

    private val EXACT_ICONS: Map<Int, Int> = mapOf(
        500 to LIGHT_RAIN, 501 to RAIN, 502 to HEAVY_RAIN, 503 to RAIN_STORM, 504 to SEVERE_RAIN_STORMS,
        511 to FREEZING_RAIN, 600 to LIGHT_SNOW, 601 to SNOW, 602 to HEAVY_SNOW, 611 to SLEET,
        701 to FOG, 741 to FOG, 721 to HAZY, 751 to SAND, 761 to DUST,
        800 to SUNNY, 801 to CLOUDY, 802 to CLOUDY, 803 to OVERCAST, 804 to OVERCAST,
    )

    /** The upper bound, in km/h, of each Beaufort force from 0 to 11; at or above the last is force 12. */
    private val BEAUFORT_KMH: DoubleArray = doubleArrayOf(1.0, 6.0, 12.0, 20.0, 29.0, 39.0, 50.0, 62.0, 75.0, 89.0, 103.0, 118.0)
}
