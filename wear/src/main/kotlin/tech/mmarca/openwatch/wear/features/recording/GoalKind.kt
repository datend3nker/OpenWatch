package tech.mmarca.openwatch.wear.features.recording

import androidx.annotation.StringRes
import java.util.Locale
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.workout.WorkoutGoal
import tech.mmarca.openwatch.wearlink.WorkoutSport

/** One number the wearer sets for a goal: stepped between [min] and [max], shown through [label] as [text]. */
internal class GoalField(
    @StringRes val label: Int,
    val step: Int,
    val min: Int,
    val max: Int,
    val text: (Int) -> String = Int::toString,
)

/**
 * A kind of goal and the numbers that make it up. The wearer picks the kind, then sets its fields: [valuesOf]
 * reads a goal of this kind as its field values, [build] makes the goal from them, [default] is the first offer.
 */
internal enum class GoalKind(
    @StringRes val label: Int,
    val fields: List<GoalField>,
    val default: WorkoutGoal,
    private val read: (WorkoutGoal) -> List<Int>?,
    private val build: (List<Int>) -> WorkoutGoal,
) {
    TIME(
        R.string.workout_goal_kind_time,
        listOf(GoalField(R.string.workout_field_minutes, step = 5, min = 5, max = 300)),
        WorkoutGoal.Time(30 * 60L),
        { (it as? WorkoutGoal.Time)?.let { g -> listOf((g.seconds / 60).toInt()) } },
        { WorkoutGoal.Time(it[0] * 60L) },
    ),
    DISTANCE(
        R.string.workout_goal_kind_distance,
        listOf(GoalField(R.string.workout_field_km, step = 500, min = 500, max = 100_000, text = ::kmText)),
        WorkoutGoal.Distance(5_000),
        { (it as? WorkoutGoal.Distance)?.let { g -> listOf(g.metres) } },
        { WorkoutGoal.Distance(it[0]) },
    ),
    PACE(
        R.string.workout_goal_kind_pace,
        listOf(
            GoalField(R.string.workout_field_km, step = 500, min = 500, max = 100_000, text = ::kmText),
            GoalField(R.string.workout_field_pace_minutes, step = 1, min = 1, max = 600),
        ),
        WorkoutGoal.Pace(5_000, 30 * 60),
        { (it as? WorkoutGoal.Pace)?.let { g -> listOf(g.metres, g.seconds / 60) } },
        { WorkoutGoal.Pace(it[0], it[1] * 60) },
    ),
    CALORIES(
        R.string.workout_goal_kind_calories,
        listOf(GoalField(R.string.workout_field_kcal, step = 50, min = 50, max = 3000)),
        WorkoutGoal.Calories(400),
        { (it as? WorkoutGoal.Calories)?.let { g -> listOf(g.kcal) } },
        { WorkoutGoal.Calories(it[0]) },
    ),
    INTERVAL(
        R.string.workout_goal_kind_interval,
        listOf(
            GoalField(R.string.workout_interval_hard, step = 15, min = 15, max = 1800),
            GoalField(R.string.workout_interval_easy, step = 15, min = 15, max = 1800),
            GoalField(R.string.workout_interval_rounds, step = 1, min = 1, max = 30),
        ),
        WorkoutGoal.Interval(workSeconds = 60, restSeconds = 60, rounds = 8),
        { (it as? WorkoutGoal.Interval)?.let { g -> listOf(g.workSeconds, g.restSeconds, g.rounds) } },
        { WorkoutGoal.Interval(it[0], it[1], it[2]) },
    ),
    ZONE(
        R.string.workout_goal_kind_zone,
        listOf(GoalField(R.string.workout_field_zone, step = 1, min = 1, max = 5)),
        WorkoutGoal.Zone(2),
        { (it as? WorkoutGoal.Zone)?.let { g -> listOf(g.zone) } },
        { WorkoutGoal.Zone(it[0]) },
    );

    /** [goal]'s field values, null when it is not of this kind. */
    fun valuesOf(goal: WorkoutGoal): List<Int>? = read(goal)

    /** The goal these [values] (one per field) make. */
    fun goalOf(values: List<Int>): WorkoutGoal = build(values)

    companion object {
        /** The kind of [goal]; null for [WorkoutGoal.Open], which has no numbers to set. */
        fun of(goal: WorkoutGoal): GoalKind? = entries.firstOrNull { it.valuesOf(goal) != null }

        /**
         * The kinds offered for [sport] on a watch that can [measures] them: distance and pace where it covers a
         * distance and has a route, energy with a body weight, a zone with a zone basis where its heart rate means something.
         */
        fun offeredFor(sport: WorkoutSport, measures: GoalMeasures): List<GoalKind> = entries.filter {
            when (it) {
                DISTANCE, PACE -> sport.gps && measures.route
                CALORIES -> measures.weight
                ZONE -> measures.zones && (activityTypeOf(sport) != ActivityType.WORKOUT || sport.gps)
                else -> true
            }
        }
    }
}

private fun kmText(metres: Int): String =
    if (metres % 1000 == 0) (metres / 1000).toString() else String.format(Locale.getDefault(), "%.1f", metres / 1000.0)
