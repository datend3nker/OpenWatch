package tech.mmarca.openwatch.wear.features.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import tech.mmarca.openwatch.wear.MeasurementSource
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.WearPermissions
import tech.mmarca.openwatch.wear.sources.SourceChoice
import tech.mmarca.openwatch.wear.ui.components.listContentPadding
import tech.mmarca.openwatch.wear.ui.preview.WearPreviews
import tech.mmarca.openwatch.wear.ui.theme.OpenWatchWearTheme
import tech.mmarca.openwatch.wearlink.HeartRateInterval

/** The recording settings' buttons: each switches its setting between two values. */
internal class RecordingSettingsActions(
    val onHeartRatePowerSave: (Boolean) -> Unit,
    val onSyncedSleepHold: (Boolean) -> Unit,
    /** Chooses a source for the heart rate, and for the HRV; one behind a grant of its own asks for it first. */
    val onHeartRateSource: (SourceChoice) -> Unit,
    val onHrvSource: (SourceChoice) -> Unit,
    /** Switches skin temperature on or off; on asks for its grant first. */
    val onSkinTemperature: (Boolean) -> Unit,
    val onSpo2AtNight: (Boolean) -> Unit,
    val onAutoPause: (Boolean) -> Unit = {},
    val onAutoDetect: (Boolean) -> Unit = {},
    val onNightHrv: (Boolean) -> Unit = {},
    val onRecordMotion: (Boolean) -> Unit = {},
    val onRunningDynamics: (Boolean) -> Unit = {},
    val onAutoStartWorkout: (Boolean) -> Unit = {},
    val onSweatLoss: (Boolean) -> Unit = {},
    val onPlatformMotion: (Boolean) -> Unit = {},
)

/**
 * The recording settings, `recording_settings`, which Settings opens: the
 * screen over its [RecordingSettingsViewModel]. Switching skin temperature or
 * SpO2 on asks for its grant; without it the setting stays off. So does an
 * HRV source behind a grant of its own; refused, the setting steps past it.
 */
@Composable
internal fun RecordingSettingsRoute() {
    val context = LocalContext.current
    val viewModel = viewModel { RecordingSettingsViewModel.create(context) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val askSkin = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.setSkinTemperature(true)
    }
    val askSpo2 = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.setSpo2AtNight(true)
    }
    // The source whose grant is being asked for, and the choices it is one of.
    var asked by remember { mutableStateOf<SourceChoice?>(null) }
    val hrvChoices by rememberUpdatedState(state.hrvChoices)
    // Refused, the source is passed over and the setting goes on to the one after it.
    val askSource = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val choice = asked
        asked = null
        val next = if (granted) choice else choice?.let { nextChoice(hrvChoices, it.id) }
        if (next != null) viewModel.setHrvSource(next.id)
    }
    val actions = remember(viewModel, askSkin, askSpo2, askSource) {
        RecordingSettingsActions(
            onHeartRatePowerSave = viewModel::setHeartRatePowerSave,
            onSyncedSleepHold = viewModel::setSyncedSleepHold,
            onHeartRateSource = { viewModel.setHeartRateSource(it.id) },
            onHrvSource = { choice ->
                val permission = choice.permission
                if (permission != null && !WearPermissions.isGranted(context, permission)) {
                    asked = choice
                    askSource.launch(permission)
                } else {
                    viewModel.setHrvSource(choice.id)
                }
            },
            onSkinTemperature = { on ->
                if (on && !WearPermissions.hasSkinTemperature(context)) askSkin.launch(WearPermissions.skinTemperature) else viewModel.setSkinTemperature(on)
            },
            onSpo2AtNight = { on ->
                if (on && !WearPermissions.hasOxygenSaturation(context)) askSpo2.launch(WearPermissions.oxygenSaturation) else viewModel.setSpo2AtNight(on)
            },
            onAutoPause = viewModel::setAutoPause,
            onAutoDetect = viewModel::setAutoDetect,
            onNightHrv = viewModel::setNightHrv,
            onRecordMotion = viewModel::setRecordMotion,
            onRunningDynamics = viewModel::setRunningDynamics,
            onAutoStartWorkout = viewModel::setAutoStartWorkout,
            onSweatLoss = viewModel::setSweatLoss,
            onPlatformMotion = viewModel::setPlatformMotion,
        )
    }
    RecordingSettingsScreen(state, actions)
}

/**
 * The watch's own recording settings ([WearSettings]), grouped under a
 * heading each (all day, sleep, workouts, Samsung sources), in the phone's
 * shape: one compact row each, its tap switches it and its long press opens
 * what it does, what it costs in battery and what it loses — the heart rate
 * outside bedtime mode and how a sleep hold works, a workout's pause by
 * itself and the offer of a walk or a run the watch sees, and, where the
 * watch's vendor offers more than the sensor, where the heart rate and the
 * HRV windows come from; skin temperature and SpO2 wherever the watch has a
 * source of each. The running service follows a change at once, and a change
 * the phone makes shows at once too.
 */
@Composable
internal fun RecordingSettingsScreen(state: RecordingSettingsUiState, actions: RecordingSettingsActions) {
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    // The setting whose explanation the long press opened: label and explained.
    var info by remember { mutableStateOf<Info?>(null) }
    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                ) { Text(stringResource(R.string.settings_recording)) }
            }
            state.settings?.let { settings ->
                recordingSettingsItems(settings, state, spec, actions) { label, explained -> info = Info(label, explained) }
            }
        }
    }
    info?.let { opened ->
        AlertDialog(
            visible = true,
            onDismissRequest = { info = null },
            confirmButton = { AlertDialogDefaults.ConfirmButton(onClick = { info = null }) },
            title = { Text(stringResource(opened.label)) },
            text = { Text(stringResource(opened.explained)) },
        )
    }
}

/** One setting's explanation, opened from its row's long press. */
private data class Info(@StringRes val label: Int, @StringRes val explained: Int)

private fun TransformingLazyColumnScope.recordingSettingsItems(
    settings: WatchPreferences,
    state: RecordingSettingsUiState,
    spec: TransformationSpec,
    actions: RecordingSettingsActions,
    showInfo: (Int, Int) -> Unit,
) {
    section(spec, R.string.settings_section_day)
    val powerSave = settings.heartRateDay == HeartRateInterval.POWER_SAVE
    setting(spec, if (powerSave) R.string.settings_heart_rate_power_save else R.string.settings_heart_rate_every_10_seconds, if (powerSave) R.string.settings_heart_rate_power_save_note else R.string.settings_heart_rate_every_10_seconds_explained, showInfo) {
     actions.onHeartRatePowerSave(!powerSave) }
    section(spec, R.string.settings_section_sleep)
    item { Line(stringResource(R.string.settings_sleep_note)) }
    val synced = settings.syncedSleepHold
    setting(spec, if (synced) R.string.settings_sleep_hold_synced else R.string.settings_sleep_hold_wake_lock, R.string.settings_sleep_hold_explained, showInfo) {
        actions.onSyncedSleepHold(!synced)
    }
    val nightHrv = settings.nightHrv
    setting(spec, if (nightHrv) R.string.settings_night_hrv_on else R.string.settings_night_hrv_off, R.string.settings_night_hrv_explained, showInfo) {
        actions.onNightHrv(!nightHrv)
    }
    section(spec, R.string.settings_section_workouts)
    val autoPause = settings.autoPause
    setting(spec, if (autoPause) R.string.settings_auto_pause_on else R.string.settings_auto_pause_off, R.string.settings_auto_pause_explained, showInfo) {
        actions.onAutoPause(!autoPause)
    }
    val autoDetect = settings.autoDetect
    setting(spec, if (autoDetect) R.string.settings_auto_detect_on else R.string.settings_auto_detect_off, R.string.settings_auto_detect_explained, showInfo) {
        actions.onAutoDetect(!autoDetect)
    }
    if (autoDetect) {
        val autoStart = settings.autoStartWorkout
        setting(spec, if (autoStart) R.string.settings_auto_start_on else R.string.settings_auto_start_off, R.string.settings_auto_start_explained, showInfo) {
            actions.onAutoStartWorkout(!autoStart)
        }
    }
    val dynamics = settings.runningDynamics
    setting(spec, if (dynamics) R.string.settings_running_dynamics_on else R.string.settings_running_dynamics_off, R.string.settings_running_dynamics_explained, showInfo) {
        actions.onRunningDynamics(!dynamics)
    }
    val recordMotion = settings.recordMotion
    setting(spec, if (recordMotion) R.string.settings_record_motion_on else R.string.settings_record_motion_off, R.string.settings_record_motion_explained, showInfo) {
        actions.onRecordMotion(!recordMotion)
    }
    val choices = state.heartRateChoices.isNotEmpty() || state.hrvChoices.isNotEmpty()
    // Skin temperature and SpO2 stand under it too, also on a watch with no choice of source (a Pixel Watch's skin sensor).
    if (choices || state.skin || state.spo2) section(spec, R.string.settings_section_sources)
    if (choices) {
        state.sourcesNote?.let { note -> item { Line(stringResource(note)) } }
        sourceSetting(spec, state.heartRateChoices, settings.heartRateSource, R.string.settings_heart_rate_source_explained, showInfo, actions.onHeartRateSource)
        sourceSetting(spec, state.hrvChoices, settings.hrvSource, R.string.settings_hrv_source_explained, showInfo, actions.onHrvSource)
    }
    if (state.motion) {
        val motion = settings.platformMotion
        setting(spec, if (motion) R.string.settings_platform_motion_on else R.string.settings_platform_motion_off, R.string.settings_platform_motion_explained, showInfo) {
            actions.onPlatformMotion(!motion)
        }
    }
    // Above the two the refusal stops: what happened, and the way out on this watch.
    state.refusedNote?.let { note -> item { Line(stringResource(note), MaterialTheme.colorScheme.error) } }
    if (state.skin) {
        val skin = settings.skinTemperature
        setting(spec, if (skin) R.string.settings_skin_temperature_on else R.string.settings_skin_temperature_off, R.string.settings_skin_explained, showInfo) {
            actions.onSkinTemperature(!skin)
        }
    }
    if (state.spo2) {
        val spo2 = settings.spo2AtNight
        setting(spec, if (spo2) R.string.settings_spo2_on else R.string.settings_spo2_off, R.string.settings_spo2_explained, showInfo) {
            actions.onSpo2AtNight(!spo2)
        }
    }
    if (state.sweatLoss) {
        val sweatLoss = settings.sweatLoss
        setting(spec, if (sweatLoss) R.string.settings_sweat_loss_on else R.string.settings_sweat_loss_off, R.string.settings_sweat_loss_explained, showInfo) {
            actions.onSweatLoss(!sweatLoss)
        }
    }
}

/** A source's setting: a button that names the source in use and steps to the next of [choices]; nothing without any. */
private fun TransformingLazyColumnScope.sourceSetting(
    spec: TransformationSpec,
    choices: List<SourceChoice>,
    chosen: MeasurementSource,
    @StringRes explained: Int,
    showInfo: (Int, Int) -> Unit,
    onChoose: (SourceChoice) -> Unit,
) {
    val current = choices.firstOrNull { it.id == chosen } ?: choices.firstOrNull() ?: return
    setting(spec, current.label, explained, showInfo) { nextChoice(choices, current.id)?.let(onChoose) }
}

/** A group of settings under its heading. */
private fun TransformingLazyColumnScope.section(spec: TransformationSpec, @StringRes title: Int) {
    item {
        ListHeader(
            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
        ) { Text(stringResource(title), style = MaterialTheme.typography.titleSmall) }
    }
}

/**
 * One setting: a button that shows how it stands and switches it on a tap,
 * and opens what it does on a long press, as the phone's info button does.
 */
private fun TransformingLazyColumnScope.setting(spec: TransformationSpec, @StringRes label: Int, @StringRes explained: Int, showInfo: (Int, Int) -> Unit, onClick: () -> Unit) {
    item {
        Button(
            onClick = onClick,
            onLongClick = { showInfo(label, explained) },
            onLongClickLabel = stringResource(R.string.settings_setting_info),
            label = { Text(stringResource(label)) },
            colors = ButtonDefaults.filledTonalButtonColors(),
            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
        )
    }
}

@Composable
private fun Line(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** The choice after [current] in [choices], round again from the last to the first; null without a choice. */
internal fun nextChoice(choices: List<SourceChoice>, current: MeasurementSource): SourceChoice? {
    if (choices.isEmpty()) return null
    return choices[(choices.indexOfFirst { it.id == current } + 1) % choices.size]
}

@WearPreviews
@Composable
private fun RecordingSettingsScreenPreview() {
    val settings = WatchPreferences(
        heartRateDay = HeartRateInterval.EVERY_10_SECONDS,
        heartRateSource = MeasurementSource.RAW_SENSOR,
        hrvSource = MeasurementSource.RAW_SENSOR,
        syncedSleepHold = true,
        skinTemperature = true,
        spo2AtNight = false,
    )
    OpenWatchWearTheme {
        AppScaffold {
            RecordingSettingsScreen(
                RecordingSettingsUiState(
                    settings,
                    heartRateChoices = listOf(SourceChoice(MeasurementSource.RAW_SENSOR, R.string.settings_heart_rate_source_sensor)),
                    hrvChoices = listOf(SourceChoice(MeasurementSource.RAW_SENSOR, R.string.status_hrv_source_ppg)),
                    skin = true,
                    spo2 = true,
                ),
                RecordingSettingsActions({}, {}, {}, {}, {}, {}),
            )
        }
    }
}
