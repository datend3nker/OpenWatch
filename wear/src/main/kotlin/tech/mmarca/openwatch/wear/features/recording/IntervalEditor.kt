package tech.mmarca.openwatch.wear.features.recording

import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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

/** The interval the wearer built last, kept so it is offered again as a template. */
internal object IntervalTemplate {
    private const val FILE = "goal_templates"
    private const val KEY = "interval"

    fun read(context: Context): WorkoutGoal.Interval? =
        WorkoutGoal.fromId(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null)) as? WorkoutGoal.Interval

    fun write(context: Context, goal: WorkoutGoal.Interval) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit { putString(KEY, goal.id) }
    }
}

private const val WORK_STEP = 15
private const val REST_STEP = 15

/** Builds an interval: the hard seconds, the easy seconds and the rounds, each with a minus and a plus. */
@Composable
internal fun IntervalEditor(start: WorkoutGoal.Interval, onStart: (WorkoutGoal.Interval) -> Unit, onBack: () -> Unit) {
    var work by rememberSaveable { mutableStateOf(start.workSeconds) }
    var rest by rememberSaveable { mutableStateOf(start.restSeconds) }
    var rounds by rememberSaveable { mutableStateOf(start.rounds) }
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item {
                ListHeader(modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(stringResource(R.string.workout_goal_custom_interval))
                }
            }
            item { Stepper(stringResource(R.string.workout_interval_hard, work), { work = (work - WORK_STEP).coerceAtLeast(WORK_STEP) }, { work = (work + WORK_STEP).coerceAtMost(1800) }) }
            item { Stepper(stringResource(R.string.workout_interval_easy, rest), { rest = (rest - REST_STEP).coerceAtLeast(REST_STEP) }, { rest = (rest + REST_STEP).coerceAtMost(1800) }) }
            item { Stepper(stringResource(R.string.workout_interval_rounds, rounds.toString()), { rounds = (rounds - 1).coerceAtLeast(1) }, { rounds = (rounds + 1).coerceAtMost(30) }) }
            item {
                Button(
                    onClick = { onStart(WorkoutGoal.Interval(work, rest, rounds)) },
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
