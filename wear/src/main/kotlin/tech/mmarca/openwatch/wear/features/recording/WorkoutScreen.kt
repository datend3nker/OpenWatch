package tech.mmarca.openwatch.wear.features.recording

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.UnitSystem
import tech.mmarca.openwatch.wear.ui.components.listContentPadding
import tech.mmarca.openwatch.wear.ui.theme.WorkoutColor
import tech.mmarca.openwatch.wear.workout.WorkoutGoal
import tech.mmarca.openwatch.wear.workout.WorkoutSnapshot
import tech.mmarca.openwatch.wear.workout.WorkoutViewModel
import tech.mmarca.openwatch.wear.workout.sportName
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * The workout on the watch, a destination of the app's navigation: pick a
 * sport, then the running workout with its time, heart rate, distance and
 * steps, pause, resume and stop, then the summary of a saved one. The
 * recording itself runs in `WearAppService` ([WorkoutRecorder]); this screen
 * shows [WorkoutState] through its [WorkoutViewModel] and sends it actions. A
 * sport with a route asks for location first, on a watch with a GPS receiver,
 * and records without a route when it is refused. After the stop, the heart
 * rate recovery's two minutes where the wearer asked for them
 * ([RecoveryScreen]), then the summary with the workout's figures. The values shown are the
 * ones the watch's sensors give ([workoutFieldsOf]). While a workout runs the screen stays on in ambient mode
 * with a dim layout of its own ([RunningWorkout]). Distances and speeds are
 * shown in [unitSystem], the one chosen in the watch's settings.
 */
@Composable
internal fun WorkoutScreen(unitSystem: UnitSystem, onClose: () -> Unit) {
    val context = LocalContext.current
    val viewModel = viewModel { WorkoutViewModel.create(context) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val zoneBasis by viewModel.zoneBasis.collectAsStateWithLifecycle()
    val hasWeight by viewModel.hasWeight.collectAsStateWithLifecycle()
    val sensors by viewModel.sensors.collectAsStateWithLifecycle()
    val figures by viewModel.figures.collectAsStateWithLifecycle()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingGoal by rememberSaveable { mutableStateOf(WorkoutGoal.Open.id) }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val sport = WorkoutSport.fromId(pending) ?: return@rememberLauncherForActivityResult
        pending = null
        viewModel.start(sport, gps = result[Manifest.permission.ACCESS_FINE_LOCATION] == true, goal = WorkoutGoal.fromId(pendingGoal))
    }

    val snapshot = state.snapshot
    val sport = state.sport
    when {
        state.running && sport != null && snapshot != null -> {
            val fields = workoutFieldsOf(sport, state.gps, sensors)
            // Remembered here, above the ambient layout: the page and an open "End workout?" outlive it.
            val screenState = rememberRecordingScreenState(fields)
            WorkoutButtonsEffect(screenState, lockAtStartOf = state.startMillis.takeIf { sport == WorkoutSport.SWIMMING_POOL })
            RunningWorkout(sport, snapshot, unitSystem) {
                RecordingScreen(
                    state = snapshot.toRecordingState(sport, sportName(sport)).copy(
                        aheadSeconds = (state.goal as? WorkoutGoal.Pace)?.aheadSeconds(snapshot),
                        goalPercent = goalPercentOf(state.goal, snapshot.copy(activeKcal = state.activeKcal), state.goalReached),
                        phase = (state.goal as? WorkoutGoal.Interval)?.phaseAt(snapshot.activeSeconds),
                        step = state.steps,
                    ),
                    fields = fields,
                    unitSystem = unitSystem,
                    zoneBasis = zoneBasis,
                    onTogglePause = viewModel::togglePause,
                    onStop = viewModel::stop,
                    screenState = screenState,
                    recoveryAtStop = viewModel::recoveryAtStop,
                )
            }
        }
        state.finished && state.recovery?.measuring == true -> state.recovery?.let { RecoveryScreen(it) }
        state.finished && sport != null && snapshot != null -> WorkoutSummaryScreen(
            state = snapshot.toRecordingState(sport, sportName(sport)),
            fields = workoutFieldsOf(sport, state.gps, sensors),
            unitSystem = unitSystem,
            onDone = {
                viewModel.closeSummary()
                onClose()
            },
            figures = figures,
            recovery = state.recovery?.falls,
        )
        choosing != null -> {
            val choice = WorkoutSport.fromId(choosing)
            if (choice == null) choosing = null else GoalPicker(
                sport = choice,
                measures = GoalMeasures(
                    route = sensors?.gps != false,
                    weight = hasWeight,
                    zones = zoneBasis != null,
                ),
                onPick = { goal ->
                    choosing = null
                    if (viewModel.needsLocation(choice)) {
                        pending = choice.id
                        pendingGoal = goal.id
                        askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    } else {
                        viewModel.start(choice, goal = goal)
                    }
                },
                onBack = { choosing = null },
            )
        }
        else -> SportPicker(onPick = { choosing = it.id }, onBack = onClose)
    }
}

@Composable
private fun SportPicker(onPick: (WorkoutSport) -> Unit, onBack: () -> Unit) {
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item {
                ListHeader(modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(stringResource(R.string.workout_pick))
                }
            }
            for (choice in WorkoutSport.entries) {
                workoutButton(spec, sportName(choice), icon = activityTypeOf(choice).icon) { onPick(choice) }
            }
            workoutButton(spec, R.string.workout_back, tonal = true, onClick = onBack)
        }
    }
}

/**
 * What this watch can measure a goal with: a route (a GPS receiver, for a sport that covers a distance), a body
 * weight for the energy estimate, and a zone basis (a maximum heart rate) for a zone. A goal it cannot measure
 * is not offered, since it would only be saved as missed.
 */
internal data class GoalMeasures(val route: Boolean, val weight: Boolean, val zones: Boolean)

private val IntervalPresets = listOf(
    WorkoutGoal.Interval(workSeconds = 60, restSeconds = 60, rounds = 8),
    WorkoutGoal.Interval(workSeconds = 240, restSeconds = 180, rounds = 4),
    WorkoutGoal.Interval(workSeconds = 30, restSeconds = 90, rounds = 10),
)

/** The goals offered for a sport: none, a time, a distance where it is measured, energy, intervals, a zone to hold. */
internal fun goalsFor(sport: WorkoutSport, measures: GoalMeasures, lastInterval: WorkoutGoal.Interval? = null): List<WorkoutGoal> = buildList {
    add(WorkoutGoal.Open)
    listOf(20, 30, 45, 60).forEach { add(WorkoutGoal.Time(it * 60L)) }
    if (sport.gps && measures.route) {
        listOf(3, 5, 10).forEach { add(WorkoutGoal.Distance(it * 1000)) }
        add(WorkoutGoal.Pace(5_000, 25 * 60))
        add(WorkoutGoal.Pace(5_000, 30 * 60))
        add(WorkoutGoal.Pace(10_000, 50 * 60))
        add(WorkoutGoal.Pace(10_000, 60 * 60))
    }
    if (measures.weight) listOf(200, 400, 600).forEach { add(WorkoutGoal.Calories(it)) }
    lastInterval?.takeIf { it !in IntervalPresets }?.let { add(it) }
    addAll(IntervalPresets)
    if (measures.zones && (activityTypeOf(sport) != ActivityType.WORKOUT || sport.gps)) listOf(2, 3).forEach { add(WorkoutGoal.Zone(it)) }
}

@Composable
private fun intervalLength(seconds: Int): String =
    if (seconds % 60 == 0) {
        stringResource(R.string.workout_interval_minutes, seconds / 60)
    } else {
        stringResource(R.string.workout_interval_seconds, seconds)
    }

internal fun goalPercentOf(goal: WorkoutGoal, snapshot: WorkoutSnapshot, reached: Boolean): Int? =
    goal.progress(snapshot)?.let { (it * 100).toInt().coerceIn(0, 100) } ?: if (reached) 100 else null

@Composable
private fun GoalPicker(sport: WorkoutSport, measures: GoalMeasures, onPick: (WorkoutGoal) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    var editing by rememberSaveable { mutableStateOf(false) }
    // Read off the main thread: the first read of the file waits on the disk.
    val last by produceState<WorkoutGoal.Interval?>(null) { value = withContext(Dispatchers.IO) { IntervalTemplate.read(context) } }
    if (editing) {
        IntervalEditor(
            start = last ?: WorkoutGoal.Interval(60, 60, 6),
            onStart = { goal ->
                IntervalTemplate.write(context, goal)
                onPick(goal)
            },
            onBack = { editing = false },
        )
        return
    }
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item {
                ListHeader(modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(stringResource(R.string.workout_goal_pick))
                }
            }
            for (goal in goalsFor(sport, measures, last)) {
                item {
                    val label = when (goal) {
                        WorkoutGoal.Open -> stringResource(R.string.workout_goal_open)
                        is WorkoutGoal.Time -> stringResource(R.string.workout_goal_minutes, (goal.seconds / 60).toInt())
                        is WorkoutGoal.Distance -> stringResource(R.string.workout_goal_km, goal.metres / 1000)
                        is WorkoutGoal.Calories -> stringResource(R.string.workout_goal_kcal, goal.kcal.toString())
                        is WorkoutGoal.Zone -> stringResource(R.string.workout_goal_zone, goal.zone)
                        is WorkoutGoal.Pace -> stringResource(R.string.workout_goal_pace, goal.metres / 1000, goal.seconds / 60)
                        is WorkoutGoal.Interval -> stringResource(R.string.workout_goal_interval, goal.rounds, intervalLength(goal.workSeconds), intervalLength(goal.restSeconds))
                        // A plan comes with a start from an app; the picker offers none.
                        is WorkoutGoal.Steps -> goal.id
                    }
                    Button(
                        onClick = { onPick(goal) },
                        label = { Text(label) },
                        colors = if (goal == WorkoutGoal.Open) ButtonDefaults.buttonColors() else ButtonDefaults.filledTonalButtonColors(),
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                    )
                }
            }
            workoutButton(spec, R.string.workout_goal_custom_interval, tonal = true) { editing = true }
            workoutButton(spec, R.string.workout_back, tonal = true, onClick = onBack)
        }
    }
}

private fun TransformingLazyColumnScope.workoutButton(
    spec: TransformationSpec,
    @StringRes label: Int,
    tonal: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    item {
        Button(
            onClick = onClick,
            icon = icon?.let { { Icon(it, contentDescription = null, tint = WorkoutColor) } },
            label = { Text(stringResource(label)) },
            colors = if (tonal) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors(),
            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
        )
    }
}
