package tech.mmarca.openwatch.activityimport

import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.healthcalculations.insights.RouteElevation
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openwatch.core.geo.SharedElevationTiles

/**
 * Swaps every point's altitude for the DEM value from [lookup]. Null as soon
 * as one point has none: a route half on the DEM and half on a drifting
 * barometer would be worse than either. The fix's vertical accuracy goes with
 * the GPS altitude it described; the elevation filter would distrust the DEM.
 */
internal fun correctRouteAltitudes(
    points: List<ExerciseRoutePoint>,
    lookup: (latitude: Double, longitude: Double) -> Double?,
): List<ExerciseRoutePoint>? {
    if (points.isEmpty()) return null
    val corrected = ArrayList<ExerciseRoutePoint>(points.size)
    for (point in points) {
        val altitude = lookup(point.latitude, point.longitude) ?: return null
        corrected += point.copy(altitudeMeters = altitude, verticalAccuracyMeters = null)
    }
    return corrected
}

/** The import with DEM altitudes and the gain recomputed from them, through the same filter a recording uses. */
internal fun RouteFileImport.withDemElevation(correctedPoints: List<ExerciseRoutePoint>): RouteFileImport =
    copy(
        points = correctedPoints,
        elevationGainedMeters = RouteElevation.routeElevationGain(correctedPoints),
    )

/** What [RouteElevationCorrector.correct] did with a route, for the importer's log. */
enum class RouteElevationOutcome {
    /** No tiles are held, or the activity has no route: nothing to do. */
    NOT_TRIED,

    /** Every point took the tile's height, and the ascent was recomputed. */
    CORRECTED,

    /** A point lies outside the tiles or on a void sample: the watch's altitudes stand. */
    NOT_COVERED,

    /** A tile could not be read: the watch's altitudes stand. */
    TILE_UNREADABLE,
}

/**
 * Replaces an imported route's altitudes with offline DEM values, as OpenVitals does for its
 * own imports. The tiles are OpenVitals': it hands them over through OpenLink while its
 * "Correct altitude from tiles" switch is on ([SharedElevationTiles]), so OpenWatch has no
 * switch and no import of its own. No tiles, or incomplete coverage, return the input unchanged.
 */
@Singleton
class RouteElevationCorrector @Inject constructor(
    private val tiles: SharedElevationTiles,
) {

    fun correct(
        routeImport: RouteFileImport,
        onOutcome: (RouteElevationOutcome) -> Unit = {},
    ): RouteFileImport = correctedPoints(routeImport.points, onOutcome)?.let(routeImport::withDemElevation) ?: routeImport

    /**
     * [points] with the tiles' altitudes, when the tiles cover every one; null otherwise, and the
     * watch's altitudes stand. The ascent from the corrected points is [RouteElevation.routeElevationGain]'s.
     */
    fun correctedPoints(
        points: List<ExerciseRoutePoint>,
        onOutcome: (RouteElevationOutcome) -> Unit = {},
    ): List<ExerciseRoutePoint>? {
        if (points.isEmpty() || !tiles.hasTiles) {
            onOutcome(RouteElevationOutcome.NOT_TRIED)
            return null
        }
        val corrected = try {
            correctRouteAltitudes(points, tiles::elevationAt)
        } catch (error: IOException) {
            // A tile that vanished under a mapping: keep what the watch said.
            onOutcome(RouteElevationOutcome.TILE_UNREADABLE)
            return null
        }
        onOutcome(if (corrected == null) RouteElevationOutcome.NOT_COVERED else RouteElevationOutcome.CORRECTED)
        return corrected
    }
}
