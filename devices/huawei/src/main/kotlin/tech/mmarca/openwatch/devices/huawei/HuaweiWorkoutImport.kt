package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import java.time.ZoneId
import tech.mmarca.healthcalculations.model.ExerciseLapData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.openwatch.devices.core.saltedRecordId
import tech.mmarca.openwatch.domain.model.ActivityExerciseSegmentWrite
import tech.mmarca.openwatch.domain.model.ActivityRecordSource
import tech.mmarca.openwatch.domain.model.ActivityWriteRequest
import tech.mmarca.openwatch.domain.model.BleCyclingCadenceSample
import tech.mmarca.openwatch.domain.model.BleHeartRateSample
import tech.mmarca.openwatch.domain.model.BlePowerSample
import tech.mmarca.openwatch.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openwatch.domain.model.BleSpeedSample
import tech.mmarca.openwatch.domain.model.BleStepsCadenceSample

/**
 * Maps a band's workout onto the activity write the app's other watches use: the session of the
 * kind the band named, its totals, its samples as series (heart rate, speed, step and pedal
 * cadence, power) and its route. Its import key is the band's salt and the workout's start, so a
 * workout fetched again updates its records. Pure: no Android, so it is testable without a device.
 */
object HuaweiWorkoutImport {

    const val VO2_PREFIX = "huawei_vo2_"

    /**
     * The workout's write: with [route] (see [routePoints]), and the ascent worked out from it
     * ([routeAscentMeters]) in place of the band's where the route's altitudes were corrected.
     */
    fun request(
        totals: HuaweiWorkoutTotals,
        samples: List<HuaweiWorkoutSample>,
        salt: String,
        route: List<ExerciseRoutePoint> = emptyList(),
        routeAscentMeters: Double? = null,
        swimLaps: List<HuaweiSwimLap> = emptyList(),
    ): ActivityWriteRequest? {
        val start = Instant.ofEpochSecond(totals.startEpochSecond)
        val end = Instant.ofEpochSecond(totals.endEpochSecond)
        if (!end.isAfter(start)) return null
        val exerciseType = exerciseType(totals.type)
        val inside = samples.filter { it.epochSecond in totals.startEpochSecond..totals.endEpochSecond }
        val running = exerciseType in RUNNING_TYPES
        val lengths = if (exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL) swimLengths(start, end, swimLaps) else emptyList()
        return ActivityWriteRequest(
            laps = lengths.map { (from, to, lap) -> ExerciseLapData(from, to, lap.distanceMeters.toDouble()) },
            exerciseSegments = lengths.map { (from, to, lap) -> ActivityExerciseSegmentWrite(from, to, strokeSegment(lap.stroke), repetitions = lap.strokes ?: 0) },
            exerciseType = exerciseType,
            startTime = start,
            endTime = end,
            stepsCount = totals.steps?.toLong()?.takeIf { it > 0 && exerciseType !in NO_STEPS },
            distanceMeters = totals.distanceMeters?.toDouble()?.takeIf { it > 0 },
            routePoints = route,
            elevationGainedMeters = (routeAscentMeters ?: totals.elevationGainMeters)?.takeIf { it > 0 },
            activeCaloriesKcal = totals.kilocalories?.toDouble()?.takeIf { it > 0 },
            bleSamples = BleRecordingSampleBuffer(
                heartRateSamples = inside.mapNotNull { sample -> sample.heartRate?.let { BleHeartRateSample(time(sample), it.toLong()) } },
                powerSamples = inside.mapNotNull { sample -> sample.watts?.let { BlePowerSample(time(sample), it.toDouble()) } },
                cyclingCadenceSamples = inside.mapNotNull { sample -> sample.rideCadence?.let { BleCyclingCadenceSample(time(sample), it.toLong()) } },
                speedSamples = inside.mapNotNull { sample ->
                    sample.metersPerSecond?.takeIf { it > 0 }?.let { BleSpeedSample(time(sample), it, isRunning = running) }
                },
                stepsCadenceSamples = inside.mapNotNull { sample ->
                    sample.stepRate?.takeIf { exerciseType in STEP_TYPES }?.let { BleStepsCadenceSample(time(sample), it.toLong()) }
                },
            ),
            source = ActivityRecordSource.WATCH,
            importKey = "huawei${salt.ifEmpty { "" }}_${totals.startEpochSecond}",
        )
    }

    /**
     * The points of a route file that fall within the workout, as Health Connect takes a route:
     * none for fewer than two. An altitude no barometer or GPS on the Earth gives is dropped.
     * Where the file holds none (a Hike's, while a Mountain hike's does), a
     * point takes the altitude of the workout's sample nearest it, within [ALTITUDE_SAMPLE_GAP_SECONDS].
     */
    fun routePoints(totals: HuaweiWorkoutTotals, route: List<HuaweiRoutePoint>, samples: List<HuaweiWorkoutSample> = emptyList()): List<ExerciseRoutePoint> {
        val heights = samples.filter { it.altitudeMeters?.let { metres -> metres in ALTITUDES } == true }.sortedBy { it.epochSecond }
        val inside = route.filter { it.epochSecond >= totals.startEpochSecond && it.epochSecond < totals.endEpochSecond }.map { point ->
            ExerciseRoutePoint(
                time = Instant.ofEpochSecond(point.epochSecond),
                latitude = point.latitude,
                longitude = point.longitude,
                altitudeMeters = point.altitudeMeters?.takeIf { it in ALTITUDES } ?: nearestAltitude(heights, point.epochSecond),
                horizontalAccuracyMeters = null,
                verticalAccuracyMeters = null,
            )
        }
        return if (inside.size >= MIN_ROUTE_POINTS) inside else emptyList()
    }

    private val ALTITUDES = -1_000.0..10_000.0

    /**
     * A pool swim's lengths laid end to end from its start, each its own time long, as a lap and
     * a segment of its stroke: none past the
     * workout's end, so Health Connect takes them.
     */
    private fun swimLengths(start: Instant, end: Instant, laps: List<HuaweiSwimLap>): List<Triple<Instant, Instant, HuaweiSwimLap>> {
        var at = start
        return laps.mapNotNull { lap ->
            val to = at.plusSeconds(lap.seconds.toLong())
            if (to.isAfter(end)) return@mapNotNull null
            Triple(at, to, lap).also { at = to }
        }
    }

    private fun strokeSegment(stroke: Int): Int = when (stroke) {
        1 -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BREASTSTROKE
        3 -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BUTTERFLY
        4 -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_BACKSTROKE
        5 -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_MIXED
        else -> ExerciseSegment.EXERCISE_SEGMENT_TYPE_SWIMMING_FREESTYLE
    }

    /** The furthest a sample may lie from a route point to give it its altitude. */
    private const val ALTITUDE_SAMPLE_GAP_SECONDS = 60L

    /** The altitude of the sample in [heights] (sorted, each with one) nearest [epochSecond], or null with none near. */
    private fun nearestAltitude(heights: List<HuaweiWorkoutSample>, epochSecond: Long): Double? {
        if (heights.isEmpty()) return null
        val at = heights.binarySearchBy(epochSecond) { it.epochSecond }.let { if (it >= 0) it else -it - 1 }
        val nearest = listOfNotNull(heights.getOrNull(at - 1), heights.getOrNull(at)).minBy { kotlin.math.abs(it.epochSecond - epochSecond) }
        return nearest.altitudeMeters.takeIf { kotlin.math.abs(nearest.epochSecond - epochSecond) <= ALTITUDE_SAMPLE_GAP_SECONDS }
    }
    private const val MIN_ROUTE_POINTS = 2

    /** The workout's VO2 max at its end, where the band gave one Health Connect takes. */
    fun vo2(totals: HuaweiWorkoutTotals, zone: ZoneId, salt: String, device: Device): Vo2MaxRecord? {
        val vo2 = totals.vo2Max ?: return null
        val at = Instant.ofEpochSecond(totals.endEpochSecond)
        return Vo2MaxRecord(
            time = at,
            zoneOffset = zone.rules.getOffset(at),
            vo2MillilitersPerMinuteKilogram = vo2,
            // The band's estimate from its heart rate and pace: none of the tests Health Connect names.
            measurementMethod = Vo2MaxRecord.MEASUREMENT_METHOD_OTHER,
            metadata = Metadata.autoRecorded(device = device, clientRecordId = saltedRecordId("$VO2_PREFIX${totals.startEpochSecond * 1000}", salt)),
        )
    }

    private fun time(sample: HuaweiWorkoutSample): Instant = Instant.ofEpochSecond(sample.epochSecond)

    /** The band's code for a kind of workout as Health Connect names it; one it has no name for is "other". */
    fun exerciseType(code: Int?): Int = TYPES[code] ?: ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT

    private val TYPES: Map<Int, Int> = buildMap {
        put(1, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING)
        put(2, ExerciseSessionRecord.EXERCISE_TYPE_WALKING)
        put(3, ExerciseSessionRecord.EXERCISE_TYPE_BIKING)
        put(4, ExerciseSessionRecord.EXERCISE_TYPE_HIKING)
        put(5, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL)
        put(6, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL)
        put(7, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY)
        put(8, ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER)
        put(11, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING)
        put(13, ExerciseSessionRecord.EXERCISE_TYPE_WALKING)
        put(14, ExerciseSessionRecord.EXERCISE_TYPE_HIKING)
        put(25, ExerciseSessionRecord.EXERCISE_TYPE_SCUBA_DIVING)
        put(128, ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS)
        put(129, ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON)
        put(130, ExerciseSessionRecord.EXERCISE_TYPE_TENNIS)
        put(131, ExerciseSessionRecord.EXERCISE_TYPE_SOCCER)
        put(132, ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL)
        put(133, ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL)
        put(134, ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL)
        put(135, ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE)
        put(136, ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE)
        put(137, ExerciseSessionRecord.EXERCISE_TYPE_YOGA)
        put(138, ExerciseSessionRecord.EXERCISE_TYPE_PILATES)
        put(139, ExerciseSessionRecord.EXERCISE_TYPE_EXERCISE_CLASS)
        put(140, ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING)
        put(141, ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY)
        put(143, ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING)
        put(145, ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING)
        put(146, ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS)
        put(147, ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS)
        for (code in listOf(148, 150, 151, 158, 159, 164, 166)) put(code, ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS)
        put(149, ExerciseSessionRecord.EXERCISE_TYPE_BOXING)
        put(152, ExerciseSessionRecord.EXERCISE_TYPE_FENCING)
        for (code in listOf(153, 154, 155, 156, 162, 165, 167)) put(code, ExerciseSessionRecord.EXERCISE_TYPE_DANCING)
        put(157, ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS)
        put(160, ExerciseSessionRecord.EXERCISE_TYPE_GYMNASTICS)
        put(161, ExerciseSessionRecord.EXERCISE_TYPE_GYMNASTICS)
        put(163, ExerciseSessionRecord.EXERCISE_TYPE_SKATING)
        put(169, ExerciseSessionRecord.EXERCISE_TYPE_FRISBEE_DISC)
        put(177, ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING)
        put(182, ExerciseSessionRecord.EXERCISE_TYPE_HANDBALL)
        put(183, ExerciseSessionRecord.EXERCISE_TYPE_BASEBALL)
        put(184, ExerciseSessionRecord.EXERCISE_TYPE_SOFTBALL)
        put(185, ExerciseSessionRecord.EXERCISE_TYPE_CRICKET)
        put(186, ExerciseSessionRecord.EXERCISE_TYPE_RUGBY)
        put(187, ExerciseSessionRecord.EXERCISE_TYPE_SOCCER)
        put(188, ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL)
        put(191, ExerciseSessionRecord.EXERCISE_TYPE_SQUASH)
        put(194, ExerciseSessionRecord.EXERCISE_TYPE_SAILING)
        put(195, ExerciseSessionRecord.EXERCISE_TYPE_SURFING)
        for (code in listOf(197, 198, 199, 202)) put(code, ExerciseSessionRecord.EXERCISE_TYPE_PADDLING)
        put(200, ExerciseSessionRecord.EXERCISE_TYPE_ROWING)
        put(203, ExerciseSessionRecord.EXERCISE_TYPE_ICE_SKATING)
        put(204, ExerciseSessionRecord.EXERCISE_TYPE_ICE_HOCKEY)
        put(209, ExerciseSessionRecord.EXERCISE_TYPE_SKATING)
        put(210, ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING)
        put(213, ExerciseSessionRecord.EXERCISE_TYPE_BIKING)
        put(214, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING)
    }

    private val RUNNING_TYPES = setOf(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL)

    /** The kinds whose step rate is a cadence of steps. */
    private val STEP_TYPES = RUNNING_TYPES + setOf(ExerciseSessionRecord.EXERCISE_TYPE_WALKING, ExerciseSessionRecord.EXERCISE_TYPE_HIKING)

    /** The kinds whose count is not of steps (strokes, revolutions). */
    private val NO_STEPS = setOf(
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE,
    )
}
