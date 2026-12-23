package tech.mmarca.openwatch.devices.huawei

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * China's map datum, GCJ-02, which a band working for a Chinese account records its routes in
 * (it takes the phone's position as such too: bit 0x20 of its GPS parameters, [HuaweiGpsSupport.mars]).
 * A route in it lies a few hundred metres off on any other map, so it is turned back into
 * WGS-84 ([toWgs84]). Outside China the datum is WGS-84 itself and nothing moves.
 *
 * The offset is the published one (Krassovsky 1940's radius, the datum's polynomials); its
 * inverse has no closed form and is found by refining a guess, to well under a metre.
 */
public object HuaweiChinaCoordinates {

    /** Whether a position lies outside the rectangle the datum is used in, where it is WGS-84 as it is. */
    public fun outOfChina(latitude: Double, longitude: Double): Boolean =
        longitude < MIN_LONGITUDE || longitude > MAX_LONGITUDE || latitude < MIN_LATITUDE || latitude > MAX_LATITUDE

    /** A WGS-84 position as GCJ-02 has it. */
    public fun toGcj02(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (outOfChina(latitude, longitude)) return latitude to longitude
        val (dLatitude, dLongitude) = offset(latitude, longitude)
        return (latitude + dLatitude) to (longitude + dLongitude)
    }

    /** A GCJ-02 position as WGS-84 has it. */
    public fun toWgs84(latitude: Double, longitude: Double): Pair<Double, Double> {
        if (outOfChina(latitude, longitude)) return latitude to longitude
        var wgsLatitude = latitude
        var wgsLongitude = longitude
        repeat(REFINEMENTS) {
            val (gcjLatitude, gcjLongitude) = toGcj02(wgsLatitude, wgsLongitude)
            wgsLatitude -= gcjLatitude - latitude
            wgsLongitude -= gcjLongitude - longitude
        }
        return wgsLatitude to wgsLongitude
    }

    /** [point] in WGS-84, its time, altitude and pause as they were. */
    public fun toWgs84(point: HuaweiRoutePoint): HuaweiRoutePoint {
        val (latitude, longitude) = toWgs84(point.latitude, point.longitude)
        return HuaweiRoutePoint(point.epochSecond, latitude, longitude, point.altitudeMeters, point.paused)
    }

    private fun offset(latitude: Double, longitude: Double): Pair<Double, Double> {
        val x = longitude - 105.0
        val y = latitude - 35.0
        var dLatitude = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x)) +
            (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0 +
            (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0 +
            (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
        var dLongitude = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x)) +
            (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0 +
            (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0 +
            (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        val radians = latitude / 180.0 * PI
        val magic = 1 - ECCENTRICITY_SQUARED * sin(radians) * sin(radians)
        val sqrtMagic = sqrt(magic)
        dLatitude = (dLatitude * 180.0) / ((RADIUS * (1 - ECCENTRICITY_SQUARED)) / (magic * sqrtMagic) * PI)
        dLongitude = (dLongitude * 180.0) / (RADIUS / sqrtMagic * cos(radians) * PI)
        return dLatitude to dLongitude
    }

    private const val RADIUS = 6_378_245.0
    private const val ECCENTRICITY_SQUARED = 0.006_693_421_622_965_943
    private const val MIN_LONGITUDE = 72.004
    private const val MAX_LONGITUDE = 137.8347
    private const val MIN_LATITUDE = 0.8293
    private const val MAX_LATITUDE = 55.8271
    private const val REFINEMENTS = 4
}
