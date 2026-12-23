package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A point of a route to follow: degrees, and metres above sea level where the route has them. */
public class HuaweiTrackPoint(public val latitude: Double, public val longitude: Double, public val altitude: Double? = null)

/**
 * A route as a band's fitness app takes it to follow: its points thinned to at most the number the
 * band named, as the vendor's app does, each with its offset in metres from the first, its place
 * in the original and its distance; for a band of the second version ([v2]) a header with the
 * route's id and name, each point's height, climb and fall, and a height profile of 84 steps.
 * Little-endian throughout.
 */
public class HuaweiRouteTrack(
    private val name: String,
    private val id: String,
    private val points: List<HuaweiTrackPoint>,
    private val v2: Boolean,
) {
    private class Point(
        var lon: Double = 0.0,
        var lat: Double = 0.0,
        var x: Int = 0,
        var y: Int = 0,
        var index: Int = 0,
        var distance: Int = 0,
        var type: Int = 0,
    ) {
        fun copy() = Point(lon, lat, x, y, index, distance, type)

        fun set(other: Point) {
            lon = other.lon; lat = other.lat; x = other.x; y = other.y; index = other.index; distance = other.distance; type = other.type
        }
    }

    private val kept = ArrayList<Point>()
    private val base = Point()
    private val current = Point()
    private val previous = Point()
    private val reference = Point()
    private val middle = Point()
    private var maxDeviation = 0
    private var slope = 0f
    private var intercept = 0f
    private var accumulated = 0
    private var maxPoints = 0

    /** The route as the band takes it, at most [maxPointNumber] points; empty for one of fewer than two points or that does not start on the Earth. */
    public fun encode(maxPointNumber: Int): ByteArray {
        if (points.size < 2) return ByteArray(0)
        val first = points[0]
        if (first.latitude == 0.0 || invalid(first.latitude, first.longitude)) return ByteArray(0)
        maxPoints = maxPointNumber
        simplify()
        // A point without a height takes the one before it.
        val altitudes = DoubleArray(points.size)
        var last = points[0].altitude ?: 0.0
        for (i in points.indices) {
            points[i].altitude?.let { last = it }
            altitudes[i] = last
        }
        val cumulative = DoubleArray(points.size)
        for (i in 1 until points.size) cumulative[i] = cumulative[i - 1] + haversine(points[i - 1].latitude, points[i - 1].longitude, points[i].latitude, points[i].longitude)
        return if (v2) version2(cumulative, altitudes, Profile(cumulative, altitudes)) else version1()
    }

    private fun simplify() {
        base.lon = points[0].longitude
        base.lat = points[0].latitude
        previous.set(base)
        current.set(base)
        accumulated = 0
        var started = false
        for (i in 1 until points.size) {
            val lat = points[i].latitude
            val lon = points[i].longitude
            if (invalid(lat, lon)) continue
            val lonJump = abs(lon - previous.lon)
            if (minOf(lonJump, 360.0 - lonJump) > MAX_JUMP_DEGREES) continue
            previous.set(current)
            current.lon = lon
            current.lat = lat
            current.x = ((lon - base.lon) * METERS_PER_DEGREE * cos(base.lat * RADIANS)).toInt()
            current.y = ((lat - base.lat) * METERS_PER_DEGREE).toInt()
            current.index = i
            accumulated += between(previous, current)
            current.distance = (accumulated + 5) / 10
            if (!started) {
                if (abs(base.lon - lon) <= TOLERANCE / cos(lat * RADIANS)) {
                    if (abs(base.lat - lat) <= TOLERANCE) continue
                    slope = tan(RIGHT_ANGLE).toFloat()
                } else {
                    slope = ((base.lat - lat) / (base.lon - lon)).toFloat()
                }
                add(base, START)
                intercept = 0f
                maxDeviation = 0
                reference.set(base)
                middle.set(base)
                started = true
            }
            segment()
        }
        if (current.index != 0) {
            add(current, CORNER)
            kept.last().distance = current.distance
        }
    }

    private fun segment() {
        if (current.index - previous.index > INDEX_GAP && between(previous, current) > POINT_GAP) {
            if (between(middle, previous) > DISTANCE_GAP && between(reference, middle) > DISTANCE_GAP) {
                line(reference, middle)
                reference.set(middle)
                add(middle, TURN)
            }
            line(reference, previous)
            reference.set(previous)
            add(reference, GAP_START)
            line(reference, current)
            reference.set(current)
            add(reference, GAP_END)
            middle.set(current)
            maxDeviation = 0
            return
        }
        val fromReference = between(current, reference)
        if (maxDeviation - fromReference > DISTANCE_GAP) {
            line(reference, middle)
            reference.set(middle)
            add(middle, CORNER)
            line(middle, current)
            maxDeviation = between(middle, current)
            middle.set(current)
            return
        }
        if (maxDeviation < fromReference) {
            middle.set(current)
            maxDeviation = fromReference
        }
        if (fromLine(current) <= POINT_GAP) return
        if (between(current, middle) > POINT_GAP) {
            line(reference, middle)
            reference.set(middle)
            add(middle, TURN)
        }
        line(reference, current)
        reference.set(current)
        add(current, STRAIGHT)
        middle.set(current)
        maxDeviation = 0
    }

    /** Keeps [point] as [type]; past [maxPoints], the two closest neighbours (never the first nor the last two) are merged. */
    private fun add(point: Point, type: Int) {
        kept += point.copy().also { it.type = type }
        val size = kept.size
        if (size <= maxPoints || size <= 3) return
        var at = -1
        var closest = Int.MAX_VALUE
        for (i in 1 until size - 2) {
            val gap = between(kept[i], kept[i + 1])
            if (gap < closest) {
                at = i
                closest = gap
            }
        }
        if (at < 0) return
        val a = kept[at]
        val b = kept[at + 1]
        val type2 = if (a.type == START) a.type else b.type
        a.lon = (a.lon + b.lon) / 2
        a.lat = (a.lat + b.lat) / 2
        a.x = (b.x + a.x) / 2
        a.y = (b.y + a.y) / 2
        a.index = (a.index + b.index) / 2
        a.distance = (a.distance + b.distance) / 2
        a.type = type2
        kept.removeAt(at + 1)
    }

    private fun line(p1: Point, p2: Point) {
        val dx = p1.x - p2.x
        slope = if (abs(dx) < 1) tan(RIGHT_ANGLE).toFloat() else (p1.y - p2.y).toFloat() / dx.toFloat()
        intercept = p1.y.toFloat() - slope * p1.x.toFloat()
    }

    private fun fromLine(point: Point): Long =
        (abs(-slope * point.x + point.y - intercept) / sqrt(slope.toDouble() * slope + 1.0)).roundToLong()

    private fun between(p1: Point, p2: Point): Int {
        val dx = (p1.x - p2.x).toDouble()
        val dy = (p1.y - p2.y).toDouble()
        return sqrt(dx * dx + dy * dy).toInt()
    }

    private fun version1(): ByteArray {
        val out = ByteBuffer.allocate(V1_HEADER + kept.size * V1_POINT).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0).putFloat(totalDistance().toFloat()).putInt(kept.size)
        for (point in kept) {
            out.putDouble(point.lon).putDouble(point.lat).putInt(point.x).putInt(point.y).putInt(point.index).putInt(point.distance)
            out.putShort(0).put(point.type.toByte()).put(ByteArray(5))
        }
        return out.array()
    }

    private fun totalDistance(): Double =
        (1 until points.size).sumOf { haversine(points[it - 1].latitude, points[it - 1].longitude, points[it].latitude, points[it].longitude) }

    private fun version2(cumulative: DoubleArray, altitudes: DoubleArray, profile: Profile): ByteArray {
        val saved = minOf(maxPoints, kept.size)
        val out = ByteBuffer.allocate(V2_HEADER + saved * V2_POINT + PROFILE_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(-1).putInt(2).putInt(0).putFloat(cumulative.last().toFloat()).putInt(saved)
        out.put(id.toByteArray().copyOf(ID_BYTES)).put(name.toByteArray().copyOf(NAME_BYTES))
        out.putFloat(profile.total3d.toFloat()).putInt(1).putInt(0).putInt(0).put(0).put(0).putShort(0)
        // The rest of the header is padding.
        out.position(V2_HEADER)
        for (point in kept.take(saved)) {
            val i = point.index
            out.putDouble(point.lon).putDouble(point.lat).putInt(point.x).putInt(point.y).putInt(i).putInt(cumulative[i].roundToInt())
            out.putShort(0).put(point.type.toByte()).put(0)
            out.putInt(altitudes[i].roundToInt()).putInt(profile.distance3d[i].roundToInt())
            out.putInt(profile.ascent[i].roundToInt()).putInt(abs(profile.descent[i]).roundToInt()).putInt(0)
        }
        out.put(profile.encode(cumulative, altitudes))
        return out.array()
    }

    /** The climb, fall and distance over the ground at each point, and the route's height in [STEPS] steps of equal distance. */
    private inner class Profile(cumulative: DoubleArray, altitudes: DoubleArray) {
        val distance3d = DoubleArray(cumulative.size)
        val ascent = DoubleArray(cumulative.size)
        val descent = DoubleArray(cumulative.size)

        init {
            for (i in 1 until cumulative.size) {
                val flat = cumulative[i] - cumulative[i - 1]
                val rise = altitudes[i] - altitudes[i - 1]
                distance3d[i] = distance3d[i - 1] + sqrt(flat * flat + rise * rise)
                ascent[i] = ascent[i - 1] + if (rise > 0) rise else 0.0
                descent[i] = descent[i - 1] + if (rise <= 0) rise else 0.0
            }
        }

        val total3d: Double get() = distance3d.last()

        fun encode(cumulative: DoubleArray, altitudes: DoubleArray): ByteArray {
            val n = cumulative.size
            val total = cumulative.last()
            val out = ByteBuffer.allocate(PROFILE_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            out.putInt(0).putInt((total * 10).toInt()).putInt((total3d * 10).toInt())
            out.putInt((ascent.last() * 10).toInt()).putInt((descent.last() * -10).toInt()).putInt(0)
            out.putInt((altitudes[0] * 10).roundToInt()).putInt(0)
            out.putDouble(points[0].longitude).putDouble(points[0].latitude)
            out.putInt((cumulative[0] * 10).toInt()).putInt((distance3d[0] * 10).toInt()).putInt((ascent[0] * 10).toInt()).putInt((descent[0] * -10).toInt())
            var elevation = (altitudes[0] * 10).roundToInt()
            var lat = points[0].latitude
            var lon = points[0].longitude
            var dist = (cumulative[0] * 10).toInt()
            var dist3d = (distance3d[0] * 10).toInt()
            var asc = (ascent[0] * 10).toInt()
            var desc = (descent[0] * -10).toInt()
            var next = 1
            var nearest = cumulative[0]
            val increment = total / STEPS / 10.0
            for (step in 1 until STEPS) {
                val target = total / STEPS * step
                // Past the last point, the last point stands.
                var closest = minOf(next, n - 1)
                var after = n - 1
                if (next < n) {
                    var best = Double.MAX_VALUE
                    for (j in next until n) {
                        val gap = abs(cumulative[j] - target)
                        if (gap < best) {
                            closest = j
                            best = gap
                        }
                        if (cumulative[j] > target) {
                            after = j
                            break
                        }
                    }
                    nearest = cumulative[closest]
                }
                if (target - increment > nearest || increment + target < nearest) {
                    val span = cumulative[after] * 10 - dist
                    val ratio = if (span == 0.0) 0.0 else (target * 10 - dist) / span
                    lat += (points[after].latitude - lat) * ratio
                    lon += (points[after].longitude - lon) * ratio
                    elevation += ((altitudes[after] * 10 - elevation) * ratio).toInt()
                    dist += (span * ratio).toInt()
                    dist3d += (ratio * (distance3d[after] * 10 - dist3d)).toInt()
                    asc += (ratio * (ascent[after] * 10 - asc)).toInt()
                    desc += (ratio * (descent[after] * -10 - desc)).toInt()
                } else {
                    lat = points[closest].latitude
                    lon = points[closest].longitude
                    next = closest + 1
                    elevation = (altitudes[closest] * 10).roundToInt()
                    dist = (cumulative[closest] * 10).toInt()
                    dist3d = (distance3d[closest] * 10).toInt()
                    asc = (ascent[closest] * 10).toInt()
                    desc = (descent[closest] * -10).toInt()
                }
                out.putInt(elevation).putInt(0).putDouble(lon).putDouble(lat).putInt(dist).putInt(dist3d).putInt(asc).putInt(desc)
                nearest = cumulative[closest]
            }
            out.putInt((altitudes[n - 1] * 10).roundToInt()).putInt(0).putDouble(points[n - 1].longitude).putDouble(points[n - 1].latitude)
            out.putInt((total * 10).toInt()).putInt((total3d * 10).toInt()).putInt((ascent.last() * 10).toInt()).putInt((descent.last() * -10).toInt())
            return out.array()
        }
    }

    public companion object {
        private const val RADIANS = Math.PI / 180.0
        private const val RIGHT_ANGLE = Math.PI / 2.0
        private const val METERS_PER_DEGREE = 1_111_949.375
        private const val EARTH_RADIUS = 6_371_393.0
        private const val TOLERANCE = 0.0001
        private const val MAX_JUMP_DEGREES = 10.0
        private const val INDEX_GAP = 30
        private const val POINT_GAP = 50
        private const val DISTANCE_GAP = 200

        /** The kinds of a kept point, as the band reads them. */
        private const val START = 1
        private const val STRAIGHT = 2
        private const val TURN = 3
        private const val CORNER = 4
        private const val GAP_START = 8
        private const val GAP_END = 9

        private const val V1_HEADER = 12
        private const val V1_POINT = 40
        private const val V2_HEADER = 0x108
        private const val V2_POINT = 0x38
        private const val ID_BYTES = 0x24
        private const val NAME_BYTES = 0x80
        private const val STEPS = 83

        /** The height profile: a header, the first point, [STEPS] - 1 steps and the last point. */
        private const val PROFILE_SIZE = 3384

        private fun invalid(lat: Double, lon: Double) = lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0

        /** The great-circle distance in metres, on the band's Earth. */
        public fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val a1 = lat1 * RADIANS
            val a2 = lat2 * RADIANS
            val dLat = sin((a1 - a2) / 2)
            val dLon = sin((lon1 * RADIANS - lon2 * RADIANS) / 2)
            val h = dLat * dLat + cos(a1) * cos(a2) * dLon * dLon
            return 2 * atan2(sqrt(h), sqrt(1 - h)) * EARTH_RADIUS
        }
    }
}
