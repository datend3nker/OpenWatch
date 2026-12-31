package tech.mmarca.openwatch.wear.features.recording

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.wear.LowerButtonMachine
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.UnitSystem
import tech.mmarca.openwatch.wear.WearSettings
import tech.mmarca.openwatch.wear.ui.components.listContentPadding
import tech.mmarca.openwatch.wear.ui.theme.WorkoutColor
import tech.mmarca.openwatch.wear.workout.GoalStageView
import tech.mmarca.openwatch.wear.workout.GpsProblem
import tech.mmarca.openwatch.wear.workout.GpsSaver
import tech.mmarca.openwatch.wear.workout.WorkoutGoal
import tech.mmarca.openwatch.wear.workout.WorkoutPlans
import tech.mmarca.openwatch.wear.workout.WorkoutSnapshot
import tech.mmarca.openwatch.wear.workout.WorkoutViewModel
import tech.mmarca.openwatch.wear.workout.sportName
import tech.mmarca.openwatch.wearlink.WearLinkPreferences as Preferences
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
    val swim by viewModel.swim.collectAsStateWithLifecycle()
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingGoal by rememberSaveable { mutableStateOf(WorkoutGoal.Open.id) }
    var pendingSaver by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val sport = WorkoutSport.fromId(pending) ?: return@rememberLauncherForActivityResult
        pending = null
        viewModel.start(sport, gps = result[Manifest.permission.ACCESS_FINE_LOCATION] == true, goal = WorkoutGoal.fromId(pendingGoal), gpsSaver = pendingSaver)
    }

    val snapshot = state.snapshot
    val sport = state.sport
    val buttons = LocalWorkoutButtons.current
    Box(Modifier.fillMaxSize()) {
        when {
            state.running && sport != null && snapshot != null -> {
                val fields = workoutFieldsOf(sport, state.gps, sensors)
                // Remembered here, above the ambient layout: the page and an open "End workout?" outlive it.
                val zoneBand = (state.goal as? WorkoutGoal.Zone)?.let { goal -> zoneBasis?.let { GoalStageView.zoneBand(it, goal.zone) } }
                val goalStage = GoalStageView.of(state.goal, snapshot.copy(activeKcal = state.activeKcal), state.steps, zoneBand, state.shadow)
                val screenState = rememberRecordingScreenState(fields, goalPage = goalStage != null)
                WorkoutButtonsEffect(
                    screenState,
                    paused = snapshot.paused,
                    onTogglePause = viewModel::togglePause,
                    onEnd = { endWorkout(screenState, viewModel::recoveryAtStop, viewModel::stop) },
                    onRecovery = { measure -> answerRecovery(screenState, measure, viewModel::stop) },
                    onNextStage = viewModel::lap,
                )
                RunningWorkout(sport, snapshot, unitSystem) {
                    RecordingScreen(
                        state = snapshot.toRecordingState(sport, sportName(sport)).copy(
                            aheadSeconds = (state.goal as? WorkoutGoal.Pace)?.aheadSeconds(snapshot),
                            locationOff = state.gpsProblem == GpsProblem.LOCATION_OFF,
                            lowBattery = state.lowBattery,
                            goalPercent = goalPercentOf(state.goal, snapshot.copy(activeKcal = state.activeKcal), state.goalReached),
                            phase = (state.goal as? WorkoutGoal.Interval)?.phaseAt(snapshot.activeSeconds),
                            step = state.steps,
                            goalStage = goalStage,
                            laps = state.laps,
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
            state.finished && sport != null && snapshot != null -> {
                val done = {
                    viewModel.closeSummary()
                    onClose()
                }
                SummaryButtonsEffect(onDone = done)
                WorkoutSummaryScreen(
                    state = snapshot.toRecordingState(sport, sportName(sport)),
                    fields = workoutFieldsOf(sport, state.gps, sensors),
                    unitSystem = unitSystem,
                    onDone = done,
                    figures = figures,
                    swim = swim,
                    recovery = state.recovery?.falls,
                )
            }
            choosing != null -> {
                val choice = WorkoutSport.fromId(choosing)
                if (choice == null) choosing = null else GoalPicker(
                    sport = choice,
                    allMeasures = GoalMeasures(
                        route = sensors?.gps != false,
                        weight = hasWeight,
                        zones = zoneBasis != null,
                    ),
                    onPick = { goal, mode ->
                        choosing = null
                        val saver = mode?.saver
                        if (mode == GpsSaver.Mode.OFF) {
                            // No location asked for: the workout records without it.
                            viewModel.start(choice, gps = false, goal = goal)
                        } else if (viewModel.needsLocation(choice)) {
                            pending = choice.id
                            pendingGoal = goal.id
                            pendingSaver = saver
                            askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                        } else {
                            viewModel.start(choice, goal = goal, gpsSaver = saver)
                        }
                    },
                    onBack = { choosing = null },
                )
            }
            else -> SportPicker(onPick = { choosing = it.id }, onBack = onClose)
        }
        HoldOverlay(buttons, paused = if (state.running) snapshot?.paused else null)
    }
}

/** The summary's "Done" on the watch's buttons: a press of the lower button or a stem key. */
@Composable
private fun SummaryButtonsEffect(onDone: () -> Unit) {
    val buttons = LocalWorkoutButtons.current
    val done by rememberUpdatedState(onDone)
    DisposableEffect(buttons) {
        buttons.handler = WorkoutButtons.Handler(
            phase = LowerButtonMachine.Phase.SUMMARY,
            onAction = { done() },
            onStem = { done() },
        )
        onDispose { buttons.handler = null }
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

internal fun goalPercentOf(goal: WorkoutGoal, snapshot: WorkoutSnapshot, reached: Boolean): Int? =
    goal.progress(snapshot)?.let { (it * 100).toInt().coerceIn(0, 100) } ?: if (reached) 100 else null

/** Saves the pool length one after the other in the order of the taps, and on after the picker is left. */
private val poolLengthWrites = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

/**
 * The goal screen: "no goal", the training plan and each kind the sport offers, cycled by a tap, a kind's numbers set
 * below, from what the wearer set last, which stays while the button goes round the other kinds. The training plan
 * lists the plans the phone gave the watch for the sport picked at the top, the one picked highlighted. The screen
 * opens on "no goal". A plan that needs a route is offered where a route can be had.
 */
@Composable
private fun GoalPicker(sport: WorkoutSport, allMeasures: GoalMeasures, onPick: (WorkoutGoal, GpsSaver.Mode?) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    // The GPS button, for a sport with a route: it starts at what the sport and the setting say.
    val modeDefault by produceState<GpsSaver.Mode?>(null, sport) {
        value = withContext(Dispatchers.IO) { GpsSaver.modeFor(sport, WearSettings.read(context).gpsSaver) }
    }
    var modeChoice by rememberSaveable { mutableStateOf<GpsSaver.Mode?>(null) }
    val mode = modeChoice ?: modeDefault
    // With GPS off a distance or pace goal and a plan with such a step cannot be followed: they are not offered.
    val measures = if (mode?.usesGps == false) allMeasures.copy(route = false) else allMeasures
    val kinds = remember(sport, measures) { GoalKind.offeredFor(sport, measures) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var planIndex by rememberSaveable { mutableStateOf(0) }
    val edited = rememberSaveable(saver = EditedGoalsSaver) { mutableStateMapOf() }
    val plans = remember(sport, measures) { WorkoutPlans.of(context).all().filter { it.isFor(sport) && it.goal.isOfferedFor(sport, measures) } }
    // Read off the main thread: the first read of the file waits on the disk.
    val last by produceState(emptyMap<GoalKind, WorkoutGoal>(), kinds) { value = withContext(Dispatchers.IO) { GoalTemplates.read(context, kinds) } }
    val options = listOf<String?>(null) + listOfNotNull(PLAN.takeIf { plans.isNotEmpty() }) + kinds.map { it.key }
    // The screen opens on "no goal"; a goal the stage just chosen cannot follow is dropped back to it.
    val current = selected?.takeIf { it in options }
    val kind = kinds.firstOrNull { it.key == current }
    val plan = plans.getOrNull(planIndex).takeIf { current == PLAN }
    val goal = kind?.let { edited[it] ?: last[it] ?: it.default } ?: plan?.goal ?: WorkoutGoal.Open
    // A pool swim's length is chosen here too, the same setting as in the settings: the last one stays.
    var poolLength by remember(sport) { mutableStateOf<Int?>(null) }
    LaunchedEffect(sport) {
        if (sport == WorkoutSport.SWIMMING_POOL) poolLength = withContext(Dispatchers.IO) { WearSettings.read(context).poolLengthMetres }
    }
    GoalEditor(
        goal = goal,
        onGoalChange = { changed -> GoalKind.of(changed)?.let { edited[it] = changed } },
        plans = plans.map { it.name },
        planMode = current == PLAN,
        planIndex = planIndex,
        onPickPlan = { planIndex = it },
        onCycle = {
            selected = options[(options.indexOf(current) + 1) % options.size]
        },
        gpsMode = mode,
        onGpsModeChange = { modeChoice = it },
        poolLengthMetres = poolLength,
        onPoolLengthChange = {
            poolLength?.let { current ->
                val lengths = Preferences.POOL_LENGTHS
                val next = lengths[(lengths.indexOf(current) + 1) % lengths.size]
                poolLength = next
                poolLengthWrites.launch { WearSettings.update(context) { it.copy(poolLengthMetres = next) } }
            }
        },
        onStart = {
            GoalTemplates.write(context, goal)
            onPick(goal, mode)
        },
        onBack = onBack,
    )
}

/** The goals set on the screen so far, kept by their ids. */
private val EditedGoalsSaver = listSaver<SnapshotStateMap<GoalKind, WorkoutGoal>, String>(
    save = { goals -> goals.values.map { it.id } },
    restore = { ids ->
        mutableStateMapOf<GoalKind, WorkoutGoal>().apply {
            for (goal in ids.map(WorkoutGoal::fromId)) GoalKind.of(goal)?.let { put(it, goal) }
        }
    },
)

private const val PLAN = "plan"

/** A plan with a distance or a pace needs a route; one of times alone does not. */
private fun WorkoutGoal.Steps.isOfferedFor(sport: WorkoutSport, measures: GoalMeasures): Boolean =
    steps.none { it.byDistance || it.hasPace } || (sport.gps && measures.route)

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
