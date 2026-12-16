package tech.mmarca.openwatch.wear.features.recording

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.ui.components.listContentPadding
import tech.mmarca.openwatch.wear.workout.WorkoutGoal

/** The goal the wearer set last for each kind, offered again as that kind's starting point. */
internal object GoalTemplates {
    private const val FILE = "goal_templates"

    fun read(context: Context, kind: GoalKind): WorkoutGoal {
        val saved = WorkoutGoal.fromId(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(kind.name, null))
        return if (kind.valuesOf(saved) != null) saved else kind.default
    }

    fun write(context: Context, goal: WorkoutGoal) {
        val kind = GoalKind.of(goal) ?: return
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putString(kind.name, goal.id) }
    }
}

/**
 * The goal screen in one: a button that cycles through "no goal", the training plan and the kinds on a tap, the
 * numbers of the kind shown as steppers below it, then the start. [kind] null is no goal, or with [planMode] the
 * training plan: [plans] are the names the phone gave the watch for this sport, listed under the button with the
 * one at [planIndex] picked, and [start] is the picked plan.
 */
@Composable
internal fun GoalEditor(
    kind: GoalKind?,
    start: WorkoutGoal,
    plans: List<String> = emptyList(),
    planMode: Boolean = false,
    planIndex: Int = 0,
    onPickPlan: (Int) -> Unit = {},
    onCycle: () -> Unit,
    onStart: (WorkoutGoal) -> Unit,
    onBack: () -> Unit,
) {
    val values = rememberSaveable(kind, saver = listSaver(
        save = { it.toList() },
        restore = { it.toMutableStateList() },
    )) { (kind?.valuesOf(start) ?: emptyList()).toMutableStateList() }
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item {
                ListHeader(modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(stringResource(R.string.workout_goal_pick))
                }
            }
            item {
                Button(
                    onClick = onCycle,
                    label = { Text(stringResource(if (planMode) R.string.workout_goal_plan else kind?.label ?: R.string.workout_goal_open)) },
                    colors = if (kind == null && !planMode) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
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
            kind?.fields?.forEachIndexed { index, field ->
                item {
                    Stepper(
                        label = stringResource(field.label, field.text(values[index])),
                        onMinus = { values[index] = (values[index] - field.step).coerceAtLeast(field.min) },
                        onPlus = { values[index] = (values[index] + field.step).coerceAtMost(field.max) },
                    )
                }
            }
            item {
                Button(
                    onClick = { onStart(kind?.goalOf(values.toList()) ?: start) },
                    label = { Text(stringResource(R.string.workout_interval_go)) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                )
            }
            item {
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

@Composable
private fun Stepper(label: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        Button(onClick = onMinus, label = { Text("−") }, colors = ButtonDefaults.filledTonalButtonColors(), modifier = Modifier.weight(1f))
        Text(label, modifier = Modifier.weight(2f))
        Button(onClick = onPlus, label = { Text("+") }, colors = ButtonDefaults.filledTonalButtonColors(), modifier = Modifier.weight(1f))
    }
}
