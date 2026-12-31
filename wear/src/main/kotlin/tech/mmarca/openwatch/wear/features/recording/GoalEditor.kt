package tech.mmarca.openwatch.wear.features.recording

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.ui.components.StepButton
import tech.mmarca.openwatch.wear.ui.components.listContentPadding
import tech.mmarca.openwatch.wear.ui.preview.WearPreviews
import tech.mmarca.openwatch.wear.ui.theme.OpenWatchWearTheme
import tech.mmarca.openwatch.wear.workout.GpsSaver
import tech.mmarca.openwatch.wear.workout.WorkoutGoal

/** The goal the wearer set last for each kind, offered again as that kind's starting point. */
internal object GoalTemplates {
    private const val FILE = "goal_templates"

    /** The kinds of [kinds] that were set before. The first read of the file waits on the disk: off the main thread. */
    fun read(context: Context, kinds: List<GoalKind>): Map<GoalKind, WorkoutGoal> {
        val saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return buildMap {
            for (kind in kinds) WorkoutGoal.fromId(saved.getString(kind.key, null)).takeIf { GoalKind.of(it) == kind }?.let { put(kind, it) }
        }
    }

    fun write(context: Context, goal: WorkoutGoal) {
        val kind = GoalKind.of(goal) ?: return
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putString(kind.key, goal.id) }
    }
}

/**
 * The goal screen in one: a button that cycles through "no goal", the training plan and the kinds on a tap, the
 * numbers of [goal] as steppers below it, the GPS button (on, saving, off) where [gpsMode] is not null (a sport with a route),
 * then the start. With [planMode] the button is the training plan:
 * [plans] are the names the phone gave the watch for this sport, listed under the button with the one at
 * [planIndex] picked, and [goal] is the picked plan. Stateless: the caller keeps the goal and applies each step.
 */
@Composable
internal fun GoalEditor(
    goal: WorkoutGoal,
    onGoalChange: (WorkoutGoal) -> Unit,
    plans: List<String> = emptyList(),
    planMode: Boolean = false,
    planIndex: Int = 0,
    onPickPlan: (Int) -> Unit = {},
    onCycle: () -> Unit,
    gpsMode: GpsSaver.Mode? = null,
    onGpsModeChange: (GpsSaver.Mode) -> Unit = {},
    poolLengthMetres: Int? = null,
    onPoolLengthChange: () -> Unit = {},
    onStart: () -> Unit,
    onBack: () -> Unit,
) {
    val kind = GoalKind.of(goal)
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item(key = "title") {
                ListHeader(modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(stringResource(R.string.workout_goal_pick))
                }
            }
            item(key = "kind") {
                Button(
                    onClick = onCycle,
                    label = { Text(stringResource(if (planMode) R.string.workout_goal_plan else kind?.label ?: R.string.workout_goal_open)) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                )
            }
            if (planMode) {
                items(plans.size) { index ->
                    Button(
                        onClick = { onPickPlan(index) },
                        label = { Text(plans[index]) },
                        colors = if (index == planIndex) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                    )
                }
            }
            if (kind != null) {
                val values = kind.valuesOf(goal).orEmpty()
                kind.fields.forEachIndexed { index, field ->
                    item(key = "${kind.key}:$index") {
                        FieldStepper(field, values[index]) { steps -> onGoalChange(kind.stepped(goal, index, steps)) }
                    }
                }
            }
            if (gpsMode != null) {
                item(key = "gps_mode") {
                    Button(
                        onClick = { onGpsModeChange(gpsMode.next()) },
                        label = { Text(stringResource(gpsModeLabel(gpsMode))) },
                        secondaryLabel = { Text(stringResource(gpsModeNote(gpsMode)), maxLines = 2) },
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                    )
                }
            }
            if (poolLengthMetres != null) {
                item(key = "pool_length") {
                    Button(
                        onClick = onPoolLengthChange,
                        label = { Text(stringResource(R.string.settings_pool_length)) },
                        secondaryLabel = { Text(stringResource(R.string.settings_pool_length_metres, poolLengthMetres)) },
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                    )
                }
            }
            item(key = "start") {
                Button(
                    onClick = onStart,
                    label = { Text(stringResource(R.string.workout_interval_go)) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                )
            }
            item(key = "back") {
                Button(
                    onClick = onBack,
                    label = { Text(stringResource(R.string.workout_back)) },
                    colors = ButtonDefaults.filledTonalButtonColors(),
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                )
            }
        }
    }
}

/** One number between its two buttons, which name it: a screen reader meets up to three pairs on this screen. */
@Composable
private fun FieldStepper(field: GoalField, value: Int, onStep: (steps: Int) -> Unit) {
    val label = stringResource(field.label, field.text(value))
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        StepButton(Icons.Outlined.Remove, "${stringResource(R.string.action_decrease)}, $label", enabled = value > field.min) { onStep(-1) }
        Text(label, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        StepButton(Icons.Outlined.Add, "${stringResource(R.string.action_increase)}, $label", enabled = value < field.max) { onStep(1) }
    }
}

@WearPreviews
@Composable
private fun GoalEditorPreview() {
    OpenWatchWearTheme {
        AppScaffold { GoalEditor(goal = GoalKind.INTERVAL.default, onGoalChange = {}, onCycle = {}, onStart = {}, onBack = {}) }
    }
}

private fun gpsModeLabel(mode: GpsSaver.Mode): Int = when (mode) {
    GpsSaver.Mode.ON -> R.string.workout_gps_on
    GpsSaver.Mode.SAVER -> R.string.workout_gps_saver
    GpsSaver.Mode.OFF -> R.string.workout_gps_off
}

/** One line under the button: what the stage keeps, and for "off" what falls away. */
private fun gpsModeNote(mode: GpsSaver.Mode): Int = when (mode) {
    GpsSaver.Mode.ON -> R.string.workout_gps_on_note
    GpsSaver.Mode.SAVER -> R.string.workout_gps_saver_note
    GpsSaver.Mode.OFF -> R.string.workout_gps_off_note
}
