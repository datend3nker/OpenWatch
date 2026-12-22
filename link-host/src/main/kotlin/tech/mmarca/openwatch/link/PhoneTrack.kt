package tech.mmarca.openwatch.link

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** One position the phone heard. Memory only: never logged, never kept past the workout, handed on only as figures. */
internal data class PhoneFix(
    val atMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double? = null,
    val accuracyMeters: Float? = null,
    val speedMetersPerSecond: Float? = null,
)

/** What a [PhoneTrack] adds up to at a moment. Elapsed seconds are the time the phone recorded, a pause not counted. */
internal data class PhoneTrackFigures(
    val elapsedSeconds: Int,
    val distanceMeters: Int,
    val ascentMeters: Int,
    val speedMetersPerSecond: Double?,
    val altitudeMeters: Int?,
    val fixCount: Int,
) {
    val isEmpty: Boolean get() = fixCount == 0
}

/**
 * The part of a workout the phone recorded while the watch was out of reach: one segment for each time the
 * fallback took over, so the distance never bridges a stretch the phone did not see. A fix is taken only when it is
 * a usable one (accuracy, time forward, a speed a person can reach), and counted only once it is [MIN_STEP_METERS]
 * from the last counted one, so a phone lying still does not walk. Not thread safe: [PhoneFallbackSession] holds the lock.
 */
internal class PhoneTrack {
    private class Segment(val startMillis: Long) {
        var endMillis: Long? = null
        var anchor: PhoneFix? = null
        var last: PhoneFix? = null
        var distanceMeters = 0.0
        var ascentMeters = 0.0
        var altitudeAnchor: Double? = null
        var fixes = 0
    }

    private val segments = mutableListOf<Segment>()

    /** Whether a segment is open: the phone is recording. */
    val isOpen: Boolean get() = segments.lastOrNull()?.endMillis == null && segments.isNotEmpty()

    /** Starts a segment at [atMillis], the moment the watch was last heard; one already open is kept. */
    fun begin(atMillis: Long) {
        if (!isOpen) segments += Segment(atMillis)
    }

    /** Forgets everything: the watch is back and its own figures hold. */
    fun clear() {
        segments.clear()
    }

    /** Closes the open segment at [atMillis]. */
    fun end(atMillis: Long) {
        val open = segments.lastOrNull()?.takeIf { it.endMillis == null } ?: return
        open.endMillis = max(atMillis, open.startMillis)
    }

    /** Takes [fix] into the open segment; false when it was not a usable one. */
    fun add(fix: PhoneFix): Boolean {
        val segment = segments.lastOrNull()?.takeIf { it.endMillis == null } ?: return false
        if (fix.accuracyMeters != null && fix.accuracyMeters > MAX_ACCURACY_METERS) return false
        val previous = segment.last
        if (previous != null) {
            val seconds = (fix.atMillis - previous.atMillis) / 1000.0
            if (seconds <= 0.0) return false
            if (haversineMeters(previous, fix) / seconds > MAX_SPEED_METERS_PER_SECOND) return false
        }
        segment.last = fix
        segment.fixes++
        val anchor = segment.anchor
        if (anchor == null) {
            segment.anchor = fix
            segment.altitudeAnchor = fix.altitudeMeters
            return true
        }
        val step = haversineMeters(anchor, fix)
        if (step >= MIN_STEP_METERS) {
            segment.distanceMeters += step
            segment.anchor = fix
        }
        val altitude = fix.altitudeMeters
        val altitudeAnchor = segment.altitudeAnchor
        if (altitude != null) {
            if (altitudeAnchor == null) {
                segment.altitudeAnchor = altitude
            } else if (abs(altitude - altitudeAnchor) >= ALTITUDE_HYSTERESIS_METERS) {
                if (altitude > altitudeAnchor) segment.ascentMeters += altitude - altitudeAnchor
                segment.altitudeAnchor = altitude
            }
        }
        return true
    }

    /** The figures as they stand at [nowMillis]; an open segment runs up to it. */
    fun figures(nowMillis: Long): PhoneTrackFigures {
        val elapsed = segments.sumOf { ((it.endMillis ?: max(nowMillis, it.startMillis)) - it.startMillis).coerceAtLeast(0L) } / 1000L
        val last = segments.lastOrNull()?.last
        return PhoneTrackFigures(
            elapsedSeconds = elapsed.toInt(),
            distanceMeters = segments.sumOf { it.distanceMeters }.toInt(),
            ascentMeters = segments.sumOf { it.ascentMeters }.toInt(),
            speedMetersPerSecond = last?.speedMetersPerSecond?.toDouble()?.takeIf { it >= 0.0 && nowMillis - (last.atMillis) <= STALE_MILLIS },
            altitudeMeters = last?.altitudeMeters?.let { Math.round(it).toInt() },
            fixCount = segments.sumOf { it.fixes },
        )
    }

    companion object {
        /** A fix less sure than this is a cell tower's guess, not a position to walk on. */
        const val MAX_ACCURACY_METERS = 40f

        /** Faster than any person on any training sport (a downhill bike or a ski): the fix jumped. */
        const val MAX_SPEED_METERS_PER_SECOND = 45.0
        const val MIN_STEP_METERS = 3.0
        const val ALTITUDE_HYSTERESIS_METERS = 3.0
        const val STALE_MILLIS = 15_000L

        private const val EARTH_RADIUS_METERS = 6_371_000.0

        internal fun haversineMeters(a: PhoneFix, b: PhoneFix): Double {
            val lat1 = Math.toRadians(a.latitude)
            val lat2 = Math.toRadians(b.latitude)
            val dLat = lat2 - lat1
            val dLon = Math.toRadians(b.longitude - a.longitude)
            val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
            return 2 * EARTH_RADIUS_METERS * atan2(sqrt(h), sqrt(1 - h))
        }
    }
}
