package tech.mmarca.openwatch.wear.features.recording

import android.text.format.DateUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.Text
import kotlin.math.abs
import kotlin.math.roundToInt
import tech.mmarca.openwatch.wear.MetricTile
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.UnitSystem
import tech.mmarca.openwatch.wear.ui.components.MetricValueRow
import tech.mmarca.openwatch.wear.ui.components.metricUnitLabel
import tech.mmarca.openwatch.wear.ui.theme.HeartColor
import tech.mmarca.openwatch.wear.ui.theme.WorkoutColor
import tech.mmarca.openwatch.wear.workout.GoalStageView
import tech.mmarca.openwatch.wear.workout.GoalStageView.Side
import tech.mmarca.openwatch.wear.workout.WorkoutGoal

private val RingInset: Dp = 6.dp
private val BarHeight: Dp = 10.dp
private val MarkerWidth: Dp = 6.dp
private val LineGap: Dp = 4.dp
private val TextInset: Dp = 8.dp

/** Seconds a kilometre to seconds a mile. */
private const val MILE_PER_KILOMETRE = 1.609344

/**
 * The page of the workout's goal or plan: what is done and left of it, how far the pace or heart rate is from what the
 * goal asks, or which stage of the plan the wearer is on. Everything is worked out by [GoalStageView]; this only draws it.
 * Direction is said in words and an arrow as well as by the bar, never by colour alone.
 */
@Composable
internal fun GoalPage(view: GoalStageView, unitSystem: UnitSystem) {
    Box(Modifier.fillMaxSize()) {
        val ring = when (view) {
            is GoalStageView.Amount -> view.fraction
            is GoalStageView.PaceTarget -> view.distance.fraction
            is GoalStageView.ShadowRace -> view.fraction
            else -> null
        }
        if (ring != null) {
            CircularProgressIndicator(
                progress = { ring },
                modifier = Modifier.fillMaxSize().padding(RingInset),
                colors = ProgressIndicatorDefaults.colors(indicatorColor = WorkoutColor),
            )
        }
        PageColumn { _ ->
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = TextInset),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LineGap),
            ) {
                when (view) {
                    is GoalStageView.Amount -> AmountLines(view, unitSystem)
                    is GoalStageView.PaceTarget -> PaceLines(view, unitSystem)
                    is GoalStageView.ZoneTarget -> ZoneLines(view)
                    is GoalStageView.IntervalRound -> IntervalLines(view)
                    is GoalStageView.PlanStage -> StageLines(view, unitSystem)
                    is GoalStageView.ShadowRace -> ShadowLines(view, unitSystem)
                    is GoalStageView.PlanDone -> Line(stringResource(R.string.goal_plan_done), MaterialTheme.typography.titleLarge, WorkoutColor)
                    GoalStageView.Waiting -> Line(stringResource(R.string.goal_no_reading), MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

@Composable
private fun Line(text: String, style: androidx.compose.ui.text.TextStyle, color: Color = MaterialTheme.colorScheme.onSurface) {
    Text(text = text, style = style, color = color, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun amountText(measure: GoalStageView.Measure, value: Int, unitSystem: UnitSystem): String = when (measure) {
    GoalStageView.Measure.TIME -> DateUtils.formatElapsedTime(value.toLong())
    GoalStageView.Measure.DISTANCE ->
        formatWorkoutDistance(value, unitSystem) + " " + stringResource(metricUnitLabel(MetricTile.DISTANCE, unitSystem))
    GoalStageView.Measure.CALORIES -> value.toString() + " " + stringResource(R.string.unit_kcal)
}

@Composable
private fun AmountLines(amount: GoalStageView.Amount, unitSystem: UnitSystem) {
    val left = amount.remaining
    // The figure to read from a distance is what is left; done of target is the line under it.
    if (amount.reached) {
        Line(stringResource(R.string.goal_reached), MaterialTheme.typography.titleLarge, WorkoutColor)
    } else if (left != null) {
        Line(stringResource(R.string.goal_left, amountText(amount.measure, left, unitSystem)), MaterialTheme.typography.numeralMedium)
    } else {
        Line(stringResource(R.string.goal_no_reading), MaterialTheme.typography.titleMedium)
    }
    amount.done?.let {
        Line(
            stringResource(R.string.goal_of, amountText(amount.measure, it, unitSystem), amountText(amount.measure, amount.target, unitSystem)),
            MaterialTheme.typography.labelMedium,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PaceLines(view: GoalStageView.PaceTarget, unitSystem: UnitSystem) {
    DeviationLines(view.deviation, unitSystem, goodText = stringResource(R.string.goal_pace_ok))
    val target = if (unitSystem == UnitSystem.IMPERIAL) (view.targetSecondsPerKm * MILE_PER_KILOMETRE).roundToInt() else view.targetSecondsPerKm
    Line(
        stringResource(
            R.string.goal_target_pace,
            formatMinutesSeconds(target),
            stringResource(paceUnit(unitSystem)),
        ),
        MaterialTheme.typography.labelMedium,
        MaterialTheme.colorScheme.onSurfaceVariant,
    )
    view.distance.remaining?.let {
        Line(
            stringResource(R.string.goal_left, amountText(GoalStageView.Measure.DISTANCE, it, unitSystem)),
            MaterialTheme.typography.labelMedium,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ZoneLines(view: GoalStageView.ZoneTarget) {
    DeviationLines(view.deviation, UnitSystem.METRIC, goodText = stringResource(R.string.goal_zone_ok))
    val low = view.lowBpm
    val high = view.highBpm
    if (low != null && high != null) {
        Line(
            stringResource(R.string.goal_zone_target, view.zone, low, high),
            MaterialTheme.typography.labelMedium,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** What a pace or heart rate is off by: the sentence with its arrow, and the bar under it. */
@Composable
private fun DeviationLines(deviation: GoalStageView.Deviation?, unitSystem: UnitSystem, goodText: String) {
    if (deviation == null) {
        Line(stringResource(R.string.goal_no_reading), MaterialTheme.typography.titleMedium)
        return
    }
    val pace = deviation.quantity == GoalStageView.Quantity.PACE
    val amount = if (pace && unitSystem == UnitSystem.IMPERIAL) (deviation.amount * MILE_PER_KILOMETRE).roundToInt() else deviation.amount
    val distanceUnit = stringResource(metricUnitLabel(MetricTile.DISTANCE, unitSystem))
    // Faster is to the right of the target pace, as a higher heart rate is: the arrow points where the reading is.
    val text = when {
        deviation.side == Side.WITHIN -> "✓ $goodText"
        pace && deviation.side == Side.ABOVE -> "→ " + stringResource(R.string.goal_pace_fast, amount, distanceUnit)
        pace -> "← " + stringResource(R.string.goal_pace_slow, amount, distanceUnit)
        deviation.side == Side.ABOVE -> "→ " + stringResource(R.string.goal_zone_above, amount)
        else -> "← " + stringResource(R.string.goal_zone_below, amount)
    }
    val color = if (deviation.side == Side.WITHIN) WorkoutColor else HeartColor
    Line(text, MaterialTheme.typography.titleLarge, color)
    DeviationBar(deviation.position, color)
}

/** A bar with its target band in the middle and a marker where the reading is: left of the band is below it. */
@Composable
private fun DeviationBar(position: Float, color: Color) {
    val track = MaterialTheme.colorScheme.surfaceContainer
    val band = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.fillMaxWidth().height(BarHeight)) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(track, size = size, cornerRadius = radius)
        val bandWidth = size.width / BAND_FRACTION_DIVISOR
        drawRoundRect(band, topLeft = Offset((size.width - bandWidth) / 2, 0f), size = Size(bandWidth, size.height), cornerRadius = radius)
        val marker = MarkerWidth.toPx()
        val centre = size.width / 2 + position.coerceIn(-1f, 1f) * (size.width - marker) / 2
        drawRoundRect(color, topLeft = Offset(centre - marker / 2, 0f), size = Size(marker, size.height), cornerRadius = radius)
    }
}

private const val BAND_FRACTION_DIVISOR = 5f

/** The lead in time and way, ahead to the right of the bar, then pace, heart rate and power against the shadow; the ring is the distance. */
@Composable
private fun ShadowLines(view: GoalStageView.ShadowRace, unitSystem: UnitSystem) {
    val status = view.status
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val color = if (status.leadSeconds >= 0) WorkoutColor else HeartColor
    val title = if (view.label.isEmpty()) stringResource(R.string.goal_shadow) else stringResource(R.string.goal_shadow_of, view.label)
    Line(if (status.finished) stringResource(R.string.goal_shadow_finished) else title, MaterialTheme.typography.labelMedium, muted)
    Line(
        (if (status.leadSeconds >= 0) "+" else "−") + DateUtils.formatElapsedTime(abs(status.leadSeconds).toLong()),
        MaterialTheme.typography.numeralMedium,
        color,
    )
    val imperial = unitSystem == UnitSystem.IMPERIAL
    val way = abs(if (imperial) (status.leadMeters * FEET_PER_METRE).roundToInt() else status.leadMeters)
    val wayUnit = stringResource(if (imperial) R.string.goal_shadow_unit_feet else R.string.goal_shadow_unit_metres)
    Line(
        stringResource(if (status.leadMeters >= 0) R.string.goal_shadow_ahead else R.string.goal_shadow_behind, way, wayUnit),
        MaterialTheme.typography.titleMedium,
        color,
    )
    DeviationBar(view.position, color)
    val pace = status.paceDeltaSecPerKm?.let { delta ->
        val shown = if (imperial) (delta * MILE_PER_KILOMETRE).roundToInt() else delta
        stringResource(R.string.goal_shadow_pace, signed(shown), stringResource(metricUnitLabel(MetricTile.DISTANCE, unitSystem)))
    }
    val body = listOfNotNull(
        status.heartRateDeltaBpm?.let { stringResource(R.string.goal_shadow_heart_rate, signed(it)) },
        status.powerDeltaWatts?.let { stringResource(R.string.goal_shadow_power, signed(it)) },
    ).joinToString(" · ")
    pace?.let { Line(it, MaterialTheme.typography.labelMedium, muted) }
    if (body.isNotEmpty()) Line(body, MaterialTheme.typography.labelMedium, muted)
}

private fun signed(value: Int): String = if (value > 0) "+$value" else value.toString().replace('-', '−')

private const val FEET_PER_METRE = 3.28084

@Composable
private fun IntervalLines(view: GoalStageView.IntervalRound) {
    Line(stringResource(R.string.goal_round_of, view.round, view.rounds), MaterialTheme.typography.labelMedium, MaterialTheme.colorScheme.onSurfaceVariant)
    Line(
        stringResource(if (view.work) R.string.goal_round_work else R.string.goal_round_rest),
        MaterialTheme.typography.titleLarge,
        if (view.work) HeartColor else WorkoutColor,
    )
    MetricValueRow(value = DateUtils.formatElapsedTime(view.remainingSeconds.toLong()), valueStyle = MaterialTheme.typography.numeralLarge)
    val next = view.nextSeconds
    Line(
        if (next == null) stringResource(R.string.goal_stage_last)
        else stringResource(
            R.string.goal_stage_next,
            stringResource(if (view.nextWork) R.string.goal_round_work else R.string.goal_round_rest),
            DateUtils.formatElapsedTime(next.toLong()),
        ),
        MaterialTheme.typography.labelMedium,
        MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun stepText(step: WorkoutGoal.Steps.Step, amount: Int, unitSystem: UnitSystem): String =
    if (step.byDistance) amountText(GoalStageView.Measure.DISTANCE, amount, unitSystem) else DateUtils.formatElapsedTime(amount.toLong())

@Composable
private fun stepName(step: WorkoutGoal.Steps.Step): String =
    stringResource(if (step.hasTarget) R.string.goal_stage_hard else R.string.goal_stage_easy)

@Composable
private fun StageLines(view: GoalStageView.PlanStage, unitSystem: UnitSystem) {
    Line(stringResource(R.string.goal_stage_of, view.index + 1, view.count), MaterialTheme.typography.labelMedium, MaterialTheme.colorScheme.onSurfaceVariant)
    Line(stepName(view.step), MaterialTheme.typography.titleLarge, if (view.step.hasTarget) HeartColor else WorkoutColor)
    Line(stringResource(R.string.goal_left, stepText(view.step, view.remaining, unitSystem)), MaterialTheme.typography.numeralMedium)
    view.step.paceFast?.let { fast ->
        view.step.paceSlow?.let { slow ->
            val a = formatPace(1000.0 / fast, unitSystem)
            val b = formatPace(1000.0 / slow, unitSystem)
            if (a != null && b != null) Line(stringResource(R.string.workout_step_pace, a, b, stringResource(paceUnit(unitSystem))), MaterialTheme.typography.labelMedium)
        }
    }
    view.step.hrLow?.let { low -> view.step.hrHigh?.let { high -> Line(stringResource(R.string.workout_step_heart_rate, low, high), MaterialTheme.typography.labelMedium) } }
    view.deviation?.let { DeviationLines(it, unitSystem, goodText = stringResource(if (it.quantity == GoalStageView.Quantity.PACE) R.string.goal_pace_ok else R.string.goal_zone_ok)) }
    val next = view.next
    Line(
        if (next == null) stringResource(R.string.goal_stage_last)
        else stringResource(R.string.goal_stage_next, stepName(next), stepText(next, next.amount, unitSystem)),
        MaterialTheme.typography.labelMedium,
        MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Seconds as minutes and seconds, "5:00": a pace, formatted outside the composition. */
private fun formatMinutesSeconds(seconds: Int): String = String.format(java.util.Locale.getDefault(), "%d:%02d", seconds / 60, seconds % 60)
