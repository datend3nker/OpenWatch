package tech.mmarca.openwatch.devices.huawei

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos

/** One point of a workout's route: where the band was at [epochSecond], and its altitude where the file holds one. */
public class HuaweiRoutePoint(
    public val epochSecond: Long,
    public val latitude: Double,
    public val longitude: Double,
    public val altitudeMeters: Double?,
    /** Whether the workout was paused there. */
    public val paused: Boolean,
)

/**
 * A workout's route file (`<number>_gps.bin`, of kind [HuaweiFileType.GPS] on the newer file
 * service): a header with the start's time and
 * position, in degrees, and whether the points carry an altitude; then a point a record, each a
 * step from the one before: seconds, and metres east and north, which add up from the start.
 * The metres turn into degrees on the Krassovsky 1940 ellipsoid's radius, which fits best. The points' altitude is whole metres.
 *
 * Little-endian throughout. A file too short for its header has no points; a point off the
 * globe is left out.
 */
public object HuaweiRouteFile {

    public fun parse(file: ByteArray): List<HuaweiRoutePoint> {
        if (file.size <= KIND_AT) return emptyList()
        val buffer = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(KIND_AT)
        val withAltitude = buffer.get().toInt() and ALTITUDE_KIND == ALTITUDE_KIND
        val pointsAt = if (withAltitude) POINTS_AT_WITH_ALTITUDE else POINTS_AT
        if (file.size < pointsAt) return emptyList()
        val startSecond = buffer.int.toLong() and 0xFFFF_FFFFL
        val startLongitude = Math.toRadians(buffer.double)
        val startLatitude = Math.toRadians(buffer.double)
        buffer.position(pointsAt)
        val pointSize = if (withAltitude) POINT_SIZE + ALTITUDE_SIZE else POINT_SIZE
        val points = ArrayList<HuaweiRoutePoint>(buffer.remaining() / pointSize)
        var second = startSecond
        var east = 0.0
        var north = 0.0
        try {
            // A point is taken while more than one point's bytes are left.
            while (buffer.remaining() > pointSize) {
                second += buffer.short
                buffer.short // Not known; perhaps the bearing.
                east += buffer.float
                north += buffer.float
                buffer.get() // Not known; perhaps the accuracy.
                buffer.get() // Not known; perhaps the speed.
                val paused = buffer.get().toInt() == 1
                val altitude = if (withAltitude) {
                    buffer.short.toDouble().also { buffer.short } // The second short is not known.
                } else {
                    null
                }
                val latitude = Math.toDegrees(north / EARTH_RADIUS + startLatitude)
                val longitude = Math.toDegrees(east / EARTH_RADIUS / cos(startLatitude) + startLongitude)
                if (latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0) {
                    points += HuaweiRoutePoint(second, latitude, longitude, altitude, paused)
                }
            }
        } catch (_: BufferUnderflowException) {
            // A file cut short keeps the points before the cut.
        }
        return points
    }

    /** The byte that says whether the points carry an altitude: its two lowest bits set. */
    private const val KIND_AT = 0x20
    private const val ALTITUDE_KIND = 0x03
    private const val POINTS_AT = 62
    private const val POINTS_AT_WITH_ALTITUDE = 70
    private const val POINT_SIZE = 15
    private const val ALTITUDE_SIZE = 4

    /** The Krassovsky 1940 ellipsoid's equatorial radius, in metres. */
    private const val EARTH_RADIUS = 6_378_245.0
}
