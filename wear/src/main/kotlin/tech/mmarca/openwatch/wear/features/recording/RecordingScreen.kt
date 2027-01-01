package tech.mmarca.openwatch.wear.features.recording

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terrain
import androidx.compose.material.icons.outlined.TrendingDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.PagerState
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.FilledIconButton
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.launch
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.openwatch.wear.MetricTile
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.UnitSystem
import tech.mmarca.openwatch.wear.features.metric.HeartZoneDisplay
import tech.mmarca.openwatch.wear.LowerButtonMachine
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wear.ui.components.MetricValueRow
import tech.mmarca.openwatch.wear.ui.components.clockClearance
import tech.mmarca.openwatch.wear.ui.components.formatCount
import tech.mmarca.openwatch.wear.ui.components.formatMetricValue
import tech.mmarca.openwatch.wear.ui.components.metricUnitLabel
import tech.mmarca.openwatch.wear.ui.preview.SampleData
import tech.mmarca.openwatch.wear.ui.preview.WearPreviews
import tech.mmarca.openwatch.wear.ui.theme.DistanceColor
import tech.mmarca.openwatch.wear.ui.theme.ElevationColor
import tech.mmarca.openwatch.wear.ui.theme.Emphasis
import tech.mmarca.openwatch.wear.ui.theme.HeartColor
import tech.mmarca.openwatch.wear.ui.theme.HeartZoneColors
import tech.mmarca.openwatch.wear.ui.theme.OpenWatchWearTheme
import tech.mmarca.openwatch.wear.ui.theme.StepsColor
import tech.mmarca.openwatch.wear.ui.theme.WorkoutColor
import tech.mmarca.openwatch.wear.workout.RecoveryAtStop
import tech.mmarca.openwatch.wear.workout.StepsTracker

internal enum class WorkoutPage { CONTROLS, OVERVIEW, GOAL, HEART, PACE }

/** The pages a workout that reports [fields] has, left to right: the controls, the overview, then the pages its values fill. */
internal fun workoutPagesOf(fields: Set<WorkoutField>, goalPage: Boolean = false): List<WorkoutPage> = buildList {
    add(WorkoutPage.CONTROLS)
    add(WorkoutPage.OVERVIEW)
    // Right after the overview, and only for a workout with a goal or a plan.
    if (goalPage) add(WorkoutPage.GOAL)
    if (WorkoutField.HEART_RATE in fields) add(WorkoutPage.HEART)
    if (fields.any { it == WorkoutField.PACE || it == WorkoutField.SPEED || it == WorkoutField.ELEVATION }) {
        add(WorkoutPage.PACE)
    }
}

/**
 * What the running workout's screen keeps while it is not drawn: the page
 * the wearer is on, and an open "End workout?" or "Measure heart rate
 * recovery?". `RunningWorkout` takes the screen out of composition in
 * ambient mode, so its caller remembers this above it
 * ([rememberRecordingScreenState]) and all are there again when the watch wakes.
 */
@Stable
class RecordingScreenState internal constructor(
    internal val pages: List<WorkoutPage>,
    internal val pagerState: PagerState,
    confirmStop: MutableState<Boolean>,
    askRecovery: MutableState<Boolean>,
) {
    /** The stage and the lap count last seen, so only a change is shown; kept here because ambient mode drops the screen. */
    internal var seenStage: Int? = null
    internal var seenLaps: Int? = null

    /** The page the lower button's last tap turned from, which a second tap of a pair turns back to. */
    internal var pageBeforeTap: Int? = null

    internal var confirmStop by confirmStop
    internal var askRecovery by askRecovery
}

/** The screen state of a workout that reports [fields], opened on the overview. */
@Composable
fun rememberRecordingScreenState(fields: Set<WorkoutField>, goalPage: Boolean = false): RecordingScreenState {
    val pages = remember(fields, goalPage) { workoutPagesOf(fields, goalPage) }
    val pagerState = rememberPagerState(initialPage = pages.indexOf(WorkoutPage.OVERVIEW)) { pages.size }
    val confirmStop = rememberSaveable { mutableStateOf(false) }
    val askRecovery = rememberSaveable { mutableStateOf(false) }
    return remember(pages, pagerState, confirmStop, askRecovery) { RecordingScreenState(pages, pagerState, confirmStop, askRecovery) }
}

/**
 * A running workout, laid out like the watch makers' own: the overview in
 * the middle, controls one swipe to the left, heart rate zones and pace to
 * the right; the crown or the bezel turns the pages too. Each page's values fill
 * the screen, in the large numerals a glance on the move can read. Only pages and
 * values the workout reports in [fields] are shown.
 * The zones are those of [zoneBasis], the maximum and resting rate the phone
 * sent; without one no zone is drawn. Stop asks "End workout?", then, where
 * [recoveryAtStop] says a recovery is worth asking about
 * ([RecoveryAtStop.LIVE]), whether to measure it, and [onStop] is told what
 * becomes of it: a rest before the stop already holds it
 * ([RecoveryAtStop.FROM_REST]), and without zones or with a heart rate too
 * low nothing is asked ([RecoveryAtStop.NONE]). The
 * screen is not held on: in ambient mode `RunningWorkout` draws its
 * own dim layout instead of this one, and [screenState] is what this one
 * finds again afterwards.
 */
@Composable
fun RecordingScreen(
    state: RecordingUiState,
    fields: Set<WorkoutField>,
    unitSystem: UnitSystem,
    zoneBasis: HeartRateZones.Basis?,
    onTogglePause: () -> Unit,
    onStop: (RecoveryAtStop) -> Unit,
    screenState: RecordingScreenState = rememberRecordingScreenState(fields),
    /** What a stop now does about the recovery (`WorkoutViewModel.recoveryAtStop`), asked once "End workout?" is confirmed. */
    recoveryAtStop: () -> RecoveryAtStop = { RecoveryAtStop.LIVE },
) {
    val pages = screenState.pages
    val pagerState = screenState.pagerState

    HorizontalPagerScaffold(pagerState = pagerState) {
        HorizontalPager(
            state = pagerState,
            // The crown turns one page a step, once it has turned far enough, with the crown's haptic. The pager
            // asks for the focus the crown's input goes to whenever its page is the active one, after a dialog too.
            rotaryScrollableBehavior = RotaryScrollableDefaults.snapBehavior(pagerState),
        ) { page ->
            when (pages[page]) {
                WorkoutPage.CONTROLS -> ControlsPage(state, onTogglePause, onStop = { screenState.confirmStop = true })
                WorkoutPage.OVERVIEW -> OverviewPage(state, fields, unitSystem, zoneBasis)
                WorkoutPage.GOAL -> state.goalStage?.let { GoalPage(it, unitSystem) }
                // The arc runs along the screen's edge: this page is the screen, and has nothing to scroll.
                WorkoutPage.HEART -> ScreenScaffold { HeartPage(state, zoneBasis) }
                WorkoutPage.PACE -> PacePage(state, fields, unitSystem)
            }
        }
    }

    StageCueEffect(screenState, state)
    AlertDialog(
        visible = screenState.confirmStop,
        onDismissRequest = { screenState.confirmStop = false },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = { endWorkout(screenState, recoveryAtStop, onStop) },
            )
        },
        title = { Text(stringResource(R.string.recording_stop_confirm)) },
    )
    RecoveryQuestion(screenState, onStop)
}

/**
 * While a workout's screen shows, the watch's lower button runs it without the touch screen
 * (`LowerButtonMachine`): a tap turns to the next page, or resumes while paused; a hold pauses, and a
 * longer hold while paused ends the workout, a ring filling meanwhile (`HoldRing`). A stem key turns to the
 * next page. The buzz of a pause or a resume comes once the recorder has paused or resumed ([paused]
 * changed), as auto-pause plays them, so a press that changed nothing gives none; a second request
 * within [PAUSE_REQUEST_WAIT_MILLIS] of the first, before the recorder answered, is not sent again. An open
 * question is answered with the button too: a tap closes "End workout?", a tap at the recovery question
 * measures, a hold skips it. [onEnd] ends the workout as the confirmed "End workout?" does.
 */
@Composable
internal fun WorkoutButtonsEffect(
    screenState: RecordingScreenState,
    paused: Boolean,
    onTogglePause: () -> Unit,
    onEnd: () -> Unit,
    onRecovery: (measure: Boolean) -> Unit,
    onNextStage: () -> Unit = {},
) {
    val buttons = LocalWorkoutButtons.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // The screen state changes as the fields do; the handler must read the one on screen.
    val current by rememberUpdatedState(screenState)
    val currentPaused by rememberUpdatedState(paused)
    val togglePause by rememberUpdatedState(onTogglePause)
    val end by rememberUpdatedState(onEnd)
    val nextStage by rememberUpdatedState(onNextStage)
    val recovery by rememberUpdatedState(onRecovery)
    // The pause state a press asked for, and when, until the recorder reports it.
    val asked = remember { PauseRequest() }
    LaunchedEffect(paused) {
        if (asked.target == paused) {
            asked.target = null
            Haptics.play(context, if (paused) HapticCue.PULSE else HapticCue.DOUBLE_PULSE)
        }
    }
    val phase = when {
        screenState.askRecovery -> LowerButtonMachine.Phase.ASKING
        screenState.confirmStop -> LowerButtonMachine.Phase.CONFIRMING
        paused -> LowerButtonMachine.Phase.PAUSED
        else -> LowerButtonMachine.Phase.RECORDING
    }
    DisposableEffect(buttons, phase) {
        val nextPage = {
            val pager = current.pagerState
            val next = (pager.currentPage + 1) % pager.pageCount
            // A second tap soon after this one is "next stage": it turns the page back to where this one left.
            current.pageBeforeTap = pager.currentPage
            Haptics.play(context, HapticCue.TICK)
            scope.launch { if (animationsOn(context)) pager.animateScrollToPage(next) else pager.scrollToPage(next) }
            Unit
        }
        val setPaused = { target: Boolean ->
            val now = SystemClock.elapsedRealtime()
            if (currentPaused != target && (asked.target == null || now - asked.atMillis > PAUSE_REQUEST_WAIT_MILLIS)) {
                asked.target = target
                asked.atMillis = now
                togglePause()
            }
            // The overview says whether the workout is paused.
            val overview = current.pages.indexOf(WorkoutPage.OVERVIEW)
            scope.launch { current.pagerState.scrollToPage(overview) }
            Unit
        }
        buttons.handler = WorkoutButtons.Handler(
            phase = phase,
            onStem = { if (phase == LowerButtonMachine.Phase.RECORDING || phase == LowerButtonMachine.Phase.PAUSED) nextPage() },
            onAction = { action ->
                when (action) {
                    LowerButtonMachine.Action.NEXT_PAGE -> nextPage()
                    LowerButtonMachine.Action.NEXT_STAGE -> {
                        // The tap before already turned the page: put it back, then take the stage (or the lap), which the
                        // recorder buzzes for as it does for the phone's lap.
                        current.pageBeforeTap?.let { back -> scope.launch { current.pagerState.scrollToPage(back) } }
                        nextStage()
                    }
                    LowerButtonMachine.Action.PAUSE -> setPaused(true)
                    LowerButtonMachine.Action.RESUME -> setPaused(false)
                    LowerButtonMachine.Action.END -> {
                        Haptics.play(context, HapticCue.HOLD_COMPLETE)
                        end()
                    }
                    LowerButtonMachine.Action.CLOSE_QUESTION -> current.confirmStop = false
                    LowerButtonMachine.Action.MEASURE_RECOVERY -> recovery(true)
                    LowerButtonMachine.Action.SKIP_RECOVERY -> {
                        Haptics.play(context, HapticCue.PULSE)
                        recovery(false)
                    }
                    LowerButtonMachine.Action.DONE -> Unit
                }
            },
        )
        onDispose { buttons.handler = null }
    }
}

/** What a press asked of the recorder: the pause state it asks for, and the request's time. */
private class PauseRequest {
    var target: Boolean? = null
    var atMillis = 0L
}

/** How long a request waits for the recorder's change before another one is sent. */
private const val PAUSE_REQUEST_WAIT_MILLIS = 1_500L

/** Ends the workout as "End workout?" confirmed does: asks about the recovery where one is worth asking about. */
internal fun endWorkout(screenState: RecordingScreenState, recoveryAtStop: () -> RecoveryAtStop, onStop: (RecoveryAtStop) -> Unit) {
    screenState.confirmStop = false
    when (val recovery = recoveryAtStop()) {
        RecoveryAtStop.LIVE -> screenState.askRecovery = true
        else -> onStop(recovery)
    }
}

/** The recovery question's answer: [measure] it or not, and the workout ends. */
internal fun answerRecovery(screenState: RecordingScreenState, measure: Boolean, onStop: (RecoveryAtStop) -> Unit) {
    screenState.askRecovery = false
    onStop(if (measure) RecoveryAtStop.LIVE else RecoveryAtStop.NONE)
}

/** After "End workout?": whether the heart rate recovery is measured. The workout ends either way, a swipe away or the back key too. */
@Composable
private fun RecoveryQuestion(screenState: RecordingScreenState, onStop: (RecoveryAtStop) -> Unit) {
    val answer = { measure: Boolean -> answerRecovery(screenState, measure, onStop) }
    AlertDialog(
        visible = screenState.askRecovery,
        onDismissRequest = { answer(false) },
        confirmButton = { AlertDialogDefaults.ConfirmButton(onClick = { answer(true) }) },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { answer(false) }) },
        title = { Text(stringResource(R.string.recovery_ask)) },
        text = {
            Column {
                Text(stringResource(R.string.recovery_instruction))
                Text(stringResource(R.string.recovery_buttons_hint), style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}

@Composable
private fun OverviewPage(
    state: RecordingUiState,
    fields: Set<WorkoutField>,
    unitSystem: UnitSystem,
    zoneBasis: HeartRateZones.Basis?,
) {
    val zone = zoneBasis?.let { basis -> state.heartRateBpm?.let { HeartZoneDisplay.zoneOf(it, basis) } }
    val rows = listOf(WorkoutField.HEART_RATE, WorkoutField.DISTANCE, WorkoutField.STEPS).filter { it in fields }
    val typography = MaterialTheme.typography
    PageColumn { fit ->
        // The round screen narrows towards its edge: with three rows under the time, the last one is a size smaller.
        // Rows short of room lose their numerals' air first, then a size: the time too, and the units with them.
        val timeStyle = when (fit) {
            PageFit.ROOMY -> typography.numeralMedium
            PageFit.TIGHT -> typography.numeralMedium.tight()
            PageFit.COMPACT -> typography.numeralSmall.tight()
        }
        val rowStyle = { field: WorkoutField ->
            when {
                fit == PageFit.COMPACT -> typography.numeralExtraSmall.tight()
                rows.size > 2 && field == rows.last() -> typography.numeralExtraSmall
                else -> typography.numeralSmall
            }.let { if (fit == PageFit.TIGHT) it.tight() else it }
        }
        val unitStyle = if (fit == PageFit.COMPACT) typography.labelSmall else typography.labelMedium
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(state.activityType.icon, null, tint = WorkoutColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            // A pause is said where the eye goes first, and stands out.
            Text(
                text = stringResource(if (state.paused) R.string.recording_paused else state.title ?: state.activityType.label),
                style = if (state.paused) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium,
                color = if (state.paused) WorkoutColor else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = DateUtils.formatElapsedTime(state.elapsedSeconds),
            style = timeStyle.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (state.paused) Emphasis.disabled else 1f),
        )
        state.phase?.takeUnless { it.done }?.let { phase ->
            Text(
                text = stringResource(
                    if (phase.work) R.string.workout_interval_work else R.string.workout_interval_rest,
                    phase.round,
                    DateUtils.formatElapsedTime(phase.remainingSeconds.toLong()),
                ),
                style = MaterialTheme.typography.titleSmall,
                color = if (phase.work) WorkoutColor else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.step?.takeUnless { it.done }?.let { position -> StepLines(position, unitSystem) }
        state.aheadSeconds?.let { ahead ->
            val clock = DateUtils.formatElapsedTime(kotlin.math.abs(ahead).toLong())
            Text(
                text = stringResource(if (ahead >= 0) R.string.workout_pace_ahead else R.string.workout_pace_behind, clock),
                style = MaterialTheme.typography.titleSmall,
                color = if (ahead >= 0) WorkoutColor else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.goalPercent?.takeIf { state.phase == null || state.phase.done }?.let { percent ->
            Text(
                text = stringResource(if (percent >= 100) R.string.workout_goal_done else R.string.workout_goal_progress, percent),
                style = MaterialTheme.typography.labelSmall,
                color = if (percent >= 100) WorkoutColor else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.locationOff || state.waitingForFix) {
            // Location switched off stands out: the wearer has to act, where a slow fix only takes waiting.
            Text(
                text = stringResource(if (state.locationOff) R.string.workout_location_off else R.string.workout_waiting_for_gps),
                style = MaterialTheme.typography.labelSmall,
                color = if (state.locationOff) WorkoutColor else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (state.gpsSaver && !state.locationOff && !state.waitingForFix) {
            Text(
                text = stringResource(R.string.workout_gps_saver_active),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (state.lowBattery) {
            Text(
                text = stringResource(R.string.workout_low_battery),
                style = MaterialTheme.typography.labelSmall,
                color = WorkoutColor,
                textAlign = TextAlign.Center,
            )
        }
        if (WorkoutField.HEART_RATE in fields) {
            FieldRow(
                icon = Icons.Outlined.FavoriteBorder,
                color = zone?.let { HeartZoneColors[it] } ?: HeartColor,
                value = state.heartRateBpm?.toString(),
                unit = stringResource(R.string.unit_bpm),
                style = rowStyle(WorkoutField.HEART_RATE),
                unitStyle = unitStyle,
            )
        }
        if (WorkoutField.DISTANCE in fields) {
            FieldRow(
                icon = Icons.Outlined.Straighten,
                color = DistanceColor,
                value = state.distanceMeters?.let { formatWorkoutDistance(it, unitSystem) },
                unit = stringResource(metricUnitLabel(MetricTile.DISTANCE, unitSystem)),
                style = rowStyle(WorkoutField.DISTANCE),
                unitStyle = unitStyle,
            )
        }
        if (WorkoutField.STEPS in fields) {
            FieldRow(
                icon = Icons.AutoMirrored.Outlined.DirectionsWalk,
                color = StepsColor,
                value = state.steps?.let(::formatCount),
                unit = stringResource(R.string.unit_steps),
                style = rowStyle(WorkoutField.STEPS),
                unitStyle = unitStyle,
            )
        }
    }
}

/** A plan's step: which of how many, what is left of it, and the pace or heart rate to hold where it has one. */
@Composable
private fun StepLines(position: StepsTracker.Position, unitSystem: UnitSystem) {
    val step = position.step ?: return
    val left = if (step.byDistance) {
        formatWorkoutDistance(position.remaining, unitSystem) + " " + stringResource(metricUnitLabel(MetricTile.DISTANCE, unitSystem))
    } else {
        DateUtils.formatElapsedTime(position.remaining.toLong())
    }
    val hard = step.hasTarget
    Text(
        text = stringResource(R.string.workout_step_line, position.index + 1, position.count, left),
        style = MaterialTheme.typography.titleSmall,
        color = if (hard) WorkoutColor else MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val fast = step.paceFast?.let { formatPace(1000.0 / it, unitSystem) }
    val slow = step.paceSlow?.let { formatPace(1000.0 / it, unitSystem) }
    if (fast != null && slow != null) {
        Text(
            text = stringResource(R.string.workout_step_pace, fast, slow, stringResource(paceUnit(unitSystem))),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val low = step.hrLow
    val high = step.hrHigh
    if (low != null && high != null) {
        Text(
            text = stringResource(R.string.workout_step_heart_rate, low, high),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HeartPage(state: RecordingUiState, zoneBasis: HeartRateZones.Basis?) {
    // Without a basis there is no reading to place: the arc stays dim and no zone is named.
    val bpm = state.heartRateBpm?.takeIf { zoneBasis != null }
    val zone = zoneBasis?.let { basis -> bpm?.let { HeartZoneDisplay.zoneOf(it, basis) } }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        HeartZoneArc(
            zone = zone,
            progress = zoneBasis?.let { basis -> bpm?.let { HeartZoneDisplay.arcProgress(it, basis) } } ?: 0f,
            modifier = Modifier.fillMaxSize(),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Outlined.FavoriteBorder,
                contentDescription = null,
                tint = zone?.let { HeartZoneColors[it] } ?: HeartColor,
                modifier = Modifier.size(24.dp),
            )
            MetricValueRow(
                value = state.heartRateBpm?.toString(),
                unit = stringResource(R.string.unit_bpm),
                valueStyle = MaterialTheme.typography.numeralLarge,
            )
            // Without a reading there is no zone to name, not even "below zone 1".
            if (bpm != null) {
                Text(
                    text = zone?.let {
                        stringResource(R.string.zone_label, it + 1, stringResource(HeartZoneDisplay.labels[it]))
                    } ?: stringResource(R.string.zone_below),
                    style = MaterialTheme.typography.titleMedium,
                    color = zone?.let { HeartZoneColors[it] } ?: MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PacePage(state: RecordingUiState, fields: Set<WorkoutField>, unitSystem: UnitSystem) {
    PageColumn { _ ->
        val speed = state.speedMetersPerSecond
        when {
            WorkoutField.PACE in fields -> BigValue(
                label = stringResource(R.string.recording_pace),
                value = speed?.let { formatPace(it, unitSystem) },
                unit = stringResource(paceUnit(unitSystem)),
            )
            WorkoutField.SPEED in fields -> BigValue(
                label = stringResource(R.string.recording_speed),
                value = speed?.let { formatSpeed(it, unitSystem) },
                unit = stringResource(speedUnit(unitSystem)),
            )
        }
        // A day on the piste shows the metres down and the top speed, not three rows of height on a round face.
        if (WorkoutField.ELEVATION in fields && WorkoutField.DESCENT !in fields) {
            FieldRow(
                icon = Icons.Outlined.Terrain,
                color = ElevationColor,
                value = state.elevationGainMeters?.let {
                    formatMetricValue(MetricTile.ELEVATION, it.toDouble(), unitSystem)
                },
                unit = stringResource(metricUnitLabel(MetricTile.ELEVATION, unitSystem)),
                style = MaterialTheme.typography.numeralSmall,
            )
        }
        if (WorkoutField.DESCENT in fields) {
            FieldRow(
                icon = Icons.Outlined.TrendingDown,
                color = ElevationColor,
                value = state.descentMeters?.let { formatMetricValue(MetricTile.ELEVATION, it.toDouble(), unitSystem) },
                unit = stringResource(metricUnitLabel(MetricTile.ELEVATION, unitSystem)),
                style = MaterialTheme.typography.numeralSmall,
            )
        }
        if (WorkoutField.MAX_SPEED in fields) {
            // At least: with sparse fixes a peak between two of them is not seen.
            FieldRow(
                icon = Icons.Outlined.Speed,
                color = DistanceColor,
                value = state.maxSpeedMetersPerSecond?.let { "≥" + formatSpeed(it, unitSystem) },
                unit = stringResource(speedUnit(unitSystem)),
                style = MaterialTheme.typography.numeralSmall,
            )
        }
    }
}

/** What the pause button does now, its caption and its name for a screen reader: resume a paused workout, pause a running one. */
@StringRes
internal fun pauseActionLabel(paused: Boolean): Int = if (paused) R.string.workout_resume else R.string.workout_pause

/**
 * Pause or resume, and stop. Each button carries its action as its content
 * description, so a screen reader names it; the caption under it says the
 * same and is left out of the semantics, or it would be read twice.
 */
@Composable
private fun ControlsPage(state: RecordingUiState, onTogglePause: () -> Unit, onStop: () -> Unit) {
    val pauseLabel = stringResource(pauseActionLabel(state.paused))
    val stopLabel = stringResource(R.string.workout_stop)
    PageColumn { _ ->
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FilledTonalIconButton(onClick = onTogglePause, modifier = Modifier.size(56.dp)) {
                    Icon(if (state.paused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, contentDescription = pauseLabel)
                }
                Text(
                    text = pauseLabel,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FilledIconButton(
                    onClick = onStop,
                    modifier = Modifier.size(56.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = stopLabel)
                }
                Text(text = stopLabel, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clearAndSetSemantics { })
            }
        }
    }
}

/**
 * How closely a page's rows are set. A page is laid out [ROOMY] first, and only when its rows do not fit
 * between the time and the page dots is it asked for again [TIGHT], then [COMPACT].
 */
internal enum class PageFit {
    /** The numerals in their full size, each on a line as tall as its font. */
    ROOMY,

    /** The same sizes, each numeral on a line as tall as its style says and no taller. */
    TIGHT,

    /** Every numeral a size down, the rows standing on each other. The labels keep the size the wearer chose. */
    COMPACT,
}

/**
 * The first of [candidates], in their order, that [heightOf] says fits [room], or the last one when none
 * does. One after a fitting one is never measured.
 */
internal fun <T> firstThatFits(candidates: List<T>, room: Int, heightOf: (T) -> Int): T =
    candidates.firstOrNull { heightOf(it) <= room } ?: candidates.last()

/**
 * One page of rows, centred between the time above and the page dots below
 * while they fit there. Rows that do not fit as they are (a small round
 * watch, a large font, every value of a run at once) are set closer
 * ([PageFit]), and only rows that do not fit even so scroll, by touch and
 * with the crown. They never run under the time or off the screen's edge:
 * the first row starts under the time and the last one clears the screen's
 * curve.
 *
 * The room is the scaffold's padding, and above it at least the time's own
 * height, which grows with the font the wearer chose ([clockClearance]). A
 * page is measured against that room, not against the whole screen: rows as
 * tall as the screen would otherwise count as fitting, and be drawn over the
 * time and the dots with nothing to scroll.
 *
 * The pager owns the horizontal drag and this column the vertical one; the
 * crown turns the pages (the pager's snap behavior), so a page too tall
 * scrolls by touch.
 */
@Composable
internal fun PageColumn(content: @Composable (fit: PageFit) -> Unit) {
    val scrollState = rememberScrollState()
    ScreenScaffold(scrollState = scrollState) { contentPadding ->
        SubcomposeLayout(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(top = max(contentPadding.calculateTopPadding(), clockClearance()), bottom = contentPadding.calculateBottomPadding())
                .padding(horizontal = 16.dp),
        ) { constraints ->
            // Inside the scroll and the padding, the least height is the room between the time and the dots.
            val room = constraints.minHeight
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val measured = mutableMapOf<PageFit, Placeable>()
            val fit = firstThatFits(PageFit.entries, room) { candidate ->
                subcompose(candidate) { PageRows(candidate, content) }.first().measure(loose).also { measured[candidate] = it }.height
            }
            val rows = measured.getValue(fit)
            val height = maxOf(rows.height, room)
            layout(constraints.maxWidth, height) {
                rows.placeRelative((constraints.maxWidth - rows.width) / 2, (height - rows.height) / 2)
            }
        }
    }
}

@Composable
private fun PageRows(fit: PageFit, content: @Composable (fit: PageFit) -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (fit == PageFit.COMPACT) 0.dp else 2.dp),
    ) {
        content(fit)
    }
}

/**
 * This numeral style on a line as tall as it says and no taller. A lone line of text is otherwise as tall as
 * its font, a sixth more than a numeral's line height: the text layout pads a tighter line back, so that an
 * accent above or a tail below is not cut. A numeral has neither, and a page short of room cannot afford the air.
 */
private fun TextStyle.tight(): TextStyle =
    copy(lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both, LineHeightStyle.Mode.Tight))

@Composable
private fun FieldRow(icon: ImageVector, color: Color, value: String?, unit: String, style: TextStyle, unitStyle: TextStyle = MaterialTheme.typography.labelMedium) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        MetricValueRow(value = value, unit = unit, valueStyle = style, unitStyle = unitStyle)
    }
}

@Composable
private fun BigValue(label: String, value: String?, unit: String) {
    Text(text = label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    MetricValueRow(value = value, unit = unit, valueStyle = MaterialTheme.typography.numeralLarge)
}

@WearPreviews
@Composable
private fun RecordingScreenPreview() {
    OpenWatchWearTheme {
        AppScaffold {
            RecordingScreen(
                state = SampleData.recording,
                fields = SampleData.workoutFields.getValue(ActivityType.RUN),
                unitSystem = UnitSystem.METRIC,
                zoneBasis = HeartRateZones.Basis(maxBpm = 190),
                onTogglePause = {},
                onStop = {},
            )
        }
    }
}

@WearPreviews
@Composable
private fun RecordingScreenPausedPreview() {
    OpenWatchWearTheme {
        AppScaffold {
            RecordingScreen(
                state = SampleData.recording.copy(paused = true),
                fields = SampleData.workoutFields.getValue(ActivityType.WORKOUT),
                unitSystem = UnitSystem.IMPERIAL,
                zoneBasis = HeartRateZones.Basis(maxBpm = 190),
                onTogglePause = {},
                onStop = {},
            )
        }
    }
}
