package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.insights.CardioMachine
import tech.mmarca.healthcalculations.insights.RunAnalysis
import tech.mmarca.healthcalculations.insights.HeartRateRecoveryQuality
import tech.mmarca.healthcalculations.insights.MachineMinute
import tech.mmarca.healthcalculations.insights.MachineSummary
import tech.mmarca.healthcalculations.insights.StrengthAnalysis
import tech.mmarca.healthcalculations.insights.StrengthSet
import tech.mmarca.healthcalculations.insights.StrengthSummary
import tech.mmarca.healthcalculations.insights.SwimLength
import tech.mmarca.healthcalculations.insights.SwimStyle
import tech.mmarca.healthcalculations.insights.SwimSummary
import tech.mmarca.openwatch.devices.core.saltedRecordId
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WorkoutMetrics
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * What a workout's figures ([WorkoutMetrics.Summary], the ones the watch shows)
 * add in Health Connect: the kilometre splits as the session's laps, a line of
 * the session's notes with the heart rate figures, and a VO2max estimate as a
 * record of its own, which needs its own grant and is left out without it.
 * The record's id follows the workout's start, so a re-pull upserts.
 *
 * Pure, so it is testable without a device.
 */
internal object WearOsWorkoutMetrics {

    const val VO2_PREFIX = "wearos_workout_vo2_"

    val vo2Permission: String = HealthPermission.getWritePermission(Vo2MaxRecord::class)

    /** Health Connect's own range for VO2max. */
    private val VO2_RANGE = 0.0..100.0

    private const val METRES_PER_KM = 1000.0

    /** The workout as the shared figures read it: the link's shape, which the phone pulled it in. */
    fun linkWorkout(workout: WearOsWorkout): WearLinkWorkout = WearLinkWorkout(
        startMillis = workout.start.toEpochMilli(),
        endMillis = workout.end.toEpochMilli(),
        exerciseType = workout.exerciseType,
        steps = workout.steps,
        distanceMetres = workout.distanceMetres,
        ascentDecimetres = workout.ascentMetres?.let { (it * DECIMETRES_PER_METRE).roundToInt() },
        pauses = workout.pauses.map { WearLinkWorkout.Pause(it.start.toEpochMilli(), it.endInclusive.toEpochMilli()) },
        route = workout.route.map {
            WearLinkWorkout.RoutePoint(
                epochMillis = it.time.toEpochMilli(),
                latitudeE7 = (it.latitude * E7).roundToInt(),
                longitudeE7 = (it.longitude * E7).roundToInt(),
                altitudeDecimetres = it.altitudeMetres?.let { metres -> (metres * DECIMETRES_PER_METRE).roundToInt() },
                accuracyDecimetres = it.accuracyMetres?.let { metres -> (metres * DECIMETRES_PER_METRE).roundToInt() },
            )
        },
        sweatLossMl = workout.sweatLossMl,
        sportId = workout.sportId,
    )

    /**
     * The laps: a pool swim's lengths, each of the pool's length (its distance over its lengths), or
     * else the splits as laps of a kilometre each; every one inside the session as Health Connect requires.
     * A downhill ski or snowboard day has none: its laps are its runs, which the phone's reader works out
     * from the minute series, and a kilometre split of a day on lifts means nothing.
     */
    fun laps(workout: WearOsWorkout, summary: WorkoutMetrics.Summary?): List<ExerciseLap> {
        if (isDownhillSnow(workout)) return emptyList()
        val lengths = WearOsWorkoutImport.analysedSegments(workout).takeIf { workout.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL }.orEmpty()
        val laps = if (lengths.isNotEmpty()) {
            val pool = workout.distanceMetres?.takeIf { it > 0 }?.let { it.toDouble() / workout.segments.size }
            lengths.map { ExerciseLap(it.start, it.end, pool?.let(Length::meters)) }
        } else {
            summary?.splits.orEmpty().map { ExerciseLap(Instant.ofEpochMilli(it.startMillis), Instant.ofEpochMilli(it.endMillis), Length.meters(METRES_PER_KM)) }
        }
        return laps.filter { !it.startTime.isBefore(workout.start) && !it.endTime.isAfter(workout.end) && it.startTime.isBefore(it.endTime) }
    }

    /** Downhill skiing or snowboarding: cross-country skiing shares the skiing type but names its sport. */
    private fun isDownhillSnow(workout: WearOsWorkout): Boolean =
        workout.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING ||
            (workout.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_SKIING && workout.sportId == null)

    /**
     * A pool swim's line for the notes: its lengths, distance, strokes, the mean SWOLF (a length's
     * seconds plus its strokes) and its main stroke, as health-calculations' [SwimSummary] counts them
     * on the watch. Null for any other workout.
     */
    fun swimNote(workout: WearOsWorkout): String? {
        val lengths = WearOsWorkoutImport.analysedSegments(workout).mapNotNull { length ->
            SwimStyle.ofSegmentType(length.segmentType)?.let {
                SwimLength(seconds(workout.start, length.start), seconds(workout.start, length.end), it, length.repetitions)
            }
        }
        val swim = SwimSummary.of(lengths).takeIf { lengths.isNotEmpty() } ?: return null
        return buildList {
            add("${lengths.size} lengths")
            workout.distanceMetres?.takeIf { it > 0 }?.let { add("$it m") }
            swim.strokes?.let { add("$it strokes") }
            swim.meanSwolf?.let { add("SWOLF ${it.roundToInt()}") }
            swim.mainStyle?.let { add("mostly ${it.name.lowercase()}") }
        }.joinToString(", ")
    }

    /**
     * A rowing machine's, an elliptical's or a stepper's line for the notes: its strokes or steps and
     * their rate over the moving minutes, as health-calculations' [MachineSummary] counts them on the
     * watch. Null for any other workout.
     */
    fun machineNote(workout: WearOsWorkout): String? {
        val machine = CardioMachine.ofExerciseType(workout.exerciseType) ?: return null
        val minutes = WearOsWorkoutImport.analysedSegments(workout).map {
            MachineMinute(seconds(workout.start, it.start), seconds(workout.start, it.end), 0.0, it.repetitions ?: 0)
        }
        val summary = MachineSummary(machine, minutes).takeIf { minutes.isNotEmpty() } ?: return null
        val unit = if (machine == CardioMachine.ROWING_MACHINE) "strokes" else "steps"
        return buildList {
            add("${summary.count} $unit")
            summary.meanRate?.let { add("${it.roundToInt()} $unit/min") }
        }.joinToString(", ")
    }

    /**
     * A strength workout's line for the notes: its sets and their repetitions, as health-calculations'
     * [StrengthAnalysis] counts them on the watch. Null for any other workout.
     */
    fun strengthNote(workout: WearOsWorkout): String? {
        if (workout.exerciseType !in StrengthAnalysis.EXERCISE_TYPES) return null
        val sets = WearOsWorkoutImport.analysedSegments(workout).map {
            StrengthSet(seconds(workout.start, it.start), seconds(workout.start, it.end), it.repetitions ?: 0)
        }
        val summary = StrengthSummary(sets).takeIf { sets.isNotEmpty() } ?: return null
        return "${sets.size} sets, ${summary.repetitions} reps (" + sets.joinToString("/") { it.repetitions.toString() } + ")"
    }

    private fun seconds(from: Instant, to: Instant): Double = Duration.between(from, to).toMillis() / 1000.0

    /**
     * One line of plain figures for the session's notes, the way another app shows a session's
     * text: the mean and highest heart rate, the minutes per zone (zone 1 first), the TRIMP and
     * the heart rate's fall after the stop, with the reading's verdict where it is less than
     * clean, as the watch's summary says it, then the sweat loss the watch estimated ([sweatLossMl]),
     * which comes without figures too, and the sport analysis' line ([swimNote], [machineNote], [strengthNote]) first. Null with nothing to say.
     */
    fun notes(summary: WorkoutMetrics.Summary?, sweatLossMl: Int? = null, analysis: String? = null): String? {
        val parts = buildList {
            analysis?.let(::add)
            if (summary != null) addAll(figureNotes(summary))
            sweatLossMl?.takeIf { it > 0 }?.let { add("Sweat loss $it ml") }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(". ")
    }

    /**
     * The sport's name where the session's exercise type alone does not tell it: cross-country skiing, which
     * shares Health Connect's skiing type with downhill ([WorkoutSport.CROSS_COUNTRY_CLASSIC], [WorkoutSport.CROSS_COUNTRY_SKATING]).
     * Plain English as the other notes, which OpenVitals reads back ("Cross-country skiing, classic"); null for any other session.
     */
    fun sportNote(workout: WearOsWorkout): String? {
        if (workout.exerciseType != ExerciseSessionRecord.EXERCISE_TYPE_SKIING) return null
        return when (WorkoutSport.fromId(workout.sportId)) {
            WorkoutSport.CROSS_COUNTRY_CLASSIC -> "Cross-country skiing, classic"
            WorkoutSport.CROSS_COUNTRY_SKATING -> "Cross-country skiing, skating"
            else -> null
        }
    }

    /**
     * The goal the wearer set, as a sentence in the words OpenVitals' recording writes too: "Goal 30 min, reached".
     * A zone goal has no verdict ("Goal stay in zone 2"): its time in the zone says how it went. A time or distance
     * that is no whole minute or kilometre is given in seconds or metres. Null for none or a name this side does not know.
     */
    fun goalNote(goal: String?): String? {
        val reached = goal?.endsWith("!") == true
        val parts = goal?.removeSuffix("!")?.split(':') ?: return null
        // A plan is named by its count of steps; what each one asks is the watch's own.
        if (parts[0] == "plan") return "Goal plan of ${parts.size - 1} steps, ${if (reached) "reached" else "not reached"}"
        val n = parts.drop(1).map { it.toIntOrNull() ?: return null }
        fun time(seconds: Int) = if (seconds % 60 == 0) "${seconds / 60} min" else "$seconds s"
        fun distance(metres: Int) = if (metres % 1000 == 0) "${metres / 1000} km" else "$metres m"
        val what = when (parts[0]) {
            "time" -> n.singleOrNull()?.let(::time)
            "distance" -> n.singleOrNull()?.let(::distance)
            "calories" -> n.singleOrNull()?.let { "$it kcal" }
            "pace" -> n.takeIf { it.size == 2 }?.let { "${distance(it[0])} in ${time(it[1])}" }
            "zone" -> return n.singleOrNull()?.let { "Goal stay in zone $it" }
            "interval" -> n.takeIf { it.size == 3 }?.let { "${it[2]} x ${it[0]} s hard, ${it[1]} s easy" }
            else -> null
        } ?: return null
        return "Goal $what, ${if (reached) "reached" else "not reached"}"
    }

    private fun figureNotes(summary: WorkoutMetrics.Summary): List<String> =
        buildList {
            if (summary.averageBpm != null && summary.maxBpm != null) add("Heart rate avg ${summary.averageBpm}, max ${summary.maxBpm} bpm")
            if (summary.zoneSeconds.any { it > 0 }) add("Zones (min) " + summary.zoneSeconds.joinToString("/") { (it / SECONDS_PER_MINUTE).toString() })
            summary.trimp?.let { add("TRIMP ${it.roundToInt()}") }
            summary.run?.let { addAll(runNotes(it)) }
            recoveryNote(summary.recovery)?.let(::add)
        }

    /** The run's figures that read as plain text: cadence, stride, estimated power, the best kilometre, the halves, the decoupling. */
    private fun runNotes(run: RunAnalysis): List<String> = buildList {
        run.averageCadenceStepsPerMinute?.let { add("Cadence ${it.roundToInt()} spm") }
        run.averageStrideLengthMeters?.let { add("Stride ${"%.2f".format(java.util.Locale.ROOT, it)} m") }
        run.averagePowerWatts?.let { add("Power ${it.roundToInt()} W (estimated from pace, grade and weight)") }
        run.bestSplitIndex?.let { index -> run.splits.firstOrNull { it.index == index }?.paceSecondsPerKilometer?.let { add("Best km $index at ${pace(it)}/km") } }
        run.secondHalfPaceDeltaSecondsPerKilometer?.let {
            val seconds = kotlin.math.abs(it).roundToInt()
            add(if (seconds == 0) "Second half at the same pace" else "Second half ${if (it < 0) "faster" else "slower"} by $seconds s/km")
        }
        run.aerobicDecouplingPercent?.let { add("Decoupling ${"%.1f".format(java.util.Locale.ROOT, it)}%") }
    }

    private fun pace(secondsPerKm: Double): String {
        val total = secondsPerKm.roundToInt()
        return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
    }

    private fun recoveryNote(recovery: WorkoutMetrics.Recovery?): String? {
        val one = recovery?.oneMinuteBpm ?: return null
        val two = recovery.twoMinutesBpm
        val falls = if (two == null) "Recovery 1 min $one bpm" else "Recovery 1 min $one, 2 min $two bpm"
        return when (recovery.quality) {
            HeartRateRecoveryQuality.NOT_COMPARABLE -> "$falls (effort not near-maximal)"
            HeartRateRecoveryQuality.APPROXIMATE -> "$falls (approximate)"
            // An invalid reading carries no fall, and nothing is said of one without data.
            HeartRateRecoveryQuality.CLEAN, HeartRateRecoveryQuality.INVALID, HeartRateRecoveryQuality.NO_DATA -> falls
        }
    }

    /** The workout's VO2max at its end, when the figures hold one in Health Connect's range; [granted] must hold its write grant. */
    fun vo2Record(workout: WearOsWorkout, summary: WorkoutMetrics.Summary, zone: ZoneId, granted: Set<String>, salt: String = ""): Vo2MaxRecord? {
        val vo2 = summary.vo2Max?.takeIf { it in VO2_RANGE && vo2Permission in granted } ?: return null
        return Vo2MaxRecord(
            time = workout.end,
            zoneOffset = zone.rules.getOffset(workout.end),
            vo2MillilitersPerMinuteKilogram = vo2,
            // An estimate from speed and heart rate reserve: none of the tests Health Connect names.
            measurementMethod = Vo2MaxRecord.MEASUREMENT_METHOD_OTHER,
            metadata = Metadata.autoRecorded(
                device = Device(type = Device.TYPE_WATCH),
                clientRecordId = saltedRecordId("$VO2_PREFIX${workout.start.toEpochMilli()}", salt),
            ),
        )
    }

    private const val E7 = 1e7
    private const val DECIMETRES_PER_METRE = 10.0
    private const val SECONDS_PER_MINUTE = 60L
}
