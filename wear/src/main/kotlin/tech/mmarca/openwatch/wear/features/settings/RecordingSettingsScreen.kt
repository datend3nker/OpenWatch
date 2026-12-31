package tech.mmarca.openwatch.wear.features.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Bloodtype
import androidx.compose.material.icons.outlined.EventSeat
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Pool
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SplitSwitchButton
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.TransformationSpec
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import tech.mmarca.openwatch.wear.MeasurementSource
import tech.mmarca.openwatch.wear.MoveHours
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.WearPermissions
import tech.mmarca.openwatch.wear.sources.SourceChoice
import tech.mmarca.openwatch.wear.ui.components.SecondaryLabel
import tech.mmarca.openwatch.wear.ui.components.listContentPadding
import tech.mmarca.openwatch.wear.ui.preview.WearPreviews
import tech.mmarca.openwatch.wear.ui.theme.OpenWatchWearTheme
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkPreferences as Preferences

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
    /** Skin temperature all day as well as asleep, where the source can; it follows the skin switch's grant. */
    val onSkinAllDay: (Boolean) -> Unit = {},
    val onAutoPause: (Boolean) -> Unit = {},
    val onAutoDetect: (Boolean) -> Unit = {},
    val onNightHrv: (Boolean) -> Unit = {},
    val onPulseWaveLog: (Boolean) -> Unit = {},
    val onDaytimeHrv: (Boolean) -> Unit = {},
    val onRecordMotion: (Boolean) -> Unit = {},
    val onRunningDynamics: (Boolean) -> Unit = {},
    val onAutoStartWorkout: (Boolean) -> Unit = {},
    val onSweatLoss: (Boolean) -> Unit = {},
    val onPlatformMotion: (Boolean) -> Unit = {},
    val onMoveReminder: (Boolean) -> Unit = {},
    val onGpsSaver: (Boolean) -> Unit = {},
    val onSleepRatingPrompt: (Boolean) -> Unit = {},
    val onPoolLength: (Int) -> Unit = {},
    val onMoveHours: () -> Unit = {},
)

/**
 * The recording settings, `recording_settings`, which Settings opens: the
 * screen over its [RecordingSettingsViewModel]. Switching skin temperature or
 * SpO2 on asks for its grant; without it the setting stays off. So does an
 * HRV source behind a grant of its own; refused, the setting steps past it.
 */
@Composable
internal fun RecordingSettingsRoute(
    page: RecordingPage? = null,
    onOpen: (RecordingPage) -> Unit = {},
    onMoveHours: () -> Unit = {},
) {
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
            onSkinAllDay = viewModel::setSkinAllDay,
            onAutoPause = viewModel::setAutoPause,
            onAutoDetect = viewModel::setAutoDetect,
            onNightHrv = viewModel::setNightHrv,
            onPulseWaveLog = viewModel::setPulseWaveLog,
            onDaytimeHrv = viewModel::setDaytimeHrv,
            onRecordMotion = viewModel::setRecordMotion,
            onRunningDynamics = viewModel::setRunningDynamics,
            onPoolLength = viewModel::setPoolLength,
            onAutoStartWorkout = viewModel::setAutoStartWorkout,
            onMoveReminder = viewModel::setMoveReminder,
            onGpsSaver = viewModel::setGpsSaver,
            onSleepRatingPrompt = viewModel::setSleepRatingPrompt,
            onSweatLoss = viewModel::setSweatLoss,
            onPlatformMotion = viewModel::setPlatformMotion,
            onMoveHours = onMoveHours,
        )
    }
    RecordingSettingsScreen(state, actions, page, onOpen)
}

/** The recording settings' pages, which the first one opens: each a group of settings under its title. */
internal enum class RecordingPage(val path: String, @StringRes val title: Int, val icon: ImageVector) {
    DAY("day", R.string.settings_section_day, Icons.Outlined.WbSunny),
    SLEEP("sleep", R.string.settings_section_sleep, Icons.Outlined.Bedtime),
    WORKOUTS("workouts", R.string.settings_section_workouts, Icons.AutoMirrored.Outlined.DirectionsRun),
    SOURCES("sources", R.string.settings_section_sources, Icons.Outlined.Sensors),
}

/**
 * The watch's own recording settings ([WearSettings]) in pages ([RecordingPage]): the first lists
 * the pages, each with how many of its switches are on, and a page holds one compact row per
 * setting, a switch with its icon whose text opens what it does (a source: a button that steps to
 * the next, its long press opens it), what it costs in battery and what it loses. All day: the
 * heart rate outside bedtime mode and the move reminder; sleep: how a sleep hold works, the night's
 * HRV, skin temperature and SpO2 wherever the watch has a source of each; workouts: a pause by
 * itself, the offer of a sport the watch sees, the sport analysis; sources: where the heart rate and
 * the HRV windows come from, where the watch's vendor offers more than the sensor. The running
 * service follows a change at once, and a change the phone makes shows at once too.
 */
@Composable
internal fun RecordingSettingsScreen(
    state: RecordingSettingsUiState,
    actions: RecordingSettingsActions,
    page: RecordingPage? = null,
    onOpen: (RecordingPage) -> Unit = {},
) {
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    // The setting whose explanation its text or long press opened: label and explained.
    var info by remember { mutableStateOf<Info?>(null) }
    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                ) { Text(stringResource(page?.title ?: R.string.settings_recording)) }
            }
            state.settings?.let { settings ->
                val showInfo = { label: Int, explained: Int -> info = Info(label, explained) }
                if (page == null) {
                    pageRows(settings, state, spec, actions, onOpen)
                } else {
                    pageItems(page, settings, state, spec, actions, showInfo)
                }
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

/** One setting's explanation, opened from its row's text or long press. */
private data class Info(@StringRes val label: Int, @StringRes val explained: Int)

/** A setting that is on or off, as its page shows it. */
private class Toggle(
    @StringRes val label: Int,
    @StringRes val explained: Int,
    val checked: Boolean,
    val icon: ImageVector,
    val onChange: (Boolean) -> Unit,
    /** A second line under the label, for a switch that is on and yet does nothing now. */
    @StringRes val note: Int? = null,
)

/** Whether [page] has anything to show on this watch: the sources page only where there is a choice or the platform's movement. */
private fun shown(page: RecordingPage, state: RecordingSettingsUiState): Boolean =
    page != RecordingPage.SOURCES || state.heartRateChoices.isNotEmpty() || state.hrvChoices.isNotEmpty() || state.motion

/** The switches of [page], in its order. */
private fun toggles(page: RecordingPage, settings: WatchPreferences, state: RecordingSettingsUiState, actions: RecordingSettingsActions): List<Toggle> =
    buildList {
        when (page) {
            RecordingPage.DAY -> {
                val powerSave = settings.heartRateDay == HeartRateInterval.POWER_SAVE
                val powerSaveExplained = if (powerSave) R.string.settings_heart_rate_power_save_note else R.string.settings_heart_rate_every_10_seconds_explained
                add(Toggle(R.string.settings_toggle_power_save, powerSaveExplained, powerSave, Icons.Outlined.BatterySaver, actions.onHeartRatePowerSave))
                val paused = R.string.move_reminder_paused_today.takeIf { settings.moveReminder && System.currentTimeMillis() < state.movePausedUntil }
                add(Toggle(R.string.settings_toggle_move_reminder, R.string.settings_move_reminder_hours_explained, settings.moveReminder, Icons.Outlined.EventSeat, actions.onMoveReminder, paused))
                if (state.pulseWave) add(Toggle(R.string.settings_toggle_pulse_wave, R.string.settings_pulse_wave_explained, settings.pulseWaveLog, Icons.Outlined.MonitorHeart, actions.onPulseWaveLog))
            }
            RecordingPage.SLEEP -> {
                add(Toggle(R.string.settings_toggle_sleep_rating, R.string.settings_sleep_rating_explained, settings.sleepRatingPrompt, Icons.Outlined.Bedtime, actions.onSleepRatingPrompt))
                add(Toggle(R.string.settings_toggle_synced_wake, R.string.settings_sleep_hold_explained, settings.syncedSleepHold, Icons.Outlined.Bedtime, actions.onSyncedSleepHold))
                add(Toggle(R.string.settings_toggle_night_hrv, R.string.settings_night_hrv_explained, settings.nightHrv, Icons.Outlined.MonitorHeart, actions.onNightHrv))
                add(Toggle(R.string.settings_toggle_daytime_hrv, R.string.settings_daytime_hrv_explained, settings.daytimeHrv, Icons.Outlined.MonitorHeart, actions.onDaytimeHrv))
                if (state.skin) add(Toggle(R.string.settings_toggle_skin, R.string.settings_skin_explained, settings.skinTemperature, Icons.Outlined.Thermostat, actions.onSkinTemperature))
                // All day follows the skin switch, where the source can.
                if (state.skin && state.skinAllDay && settings.skinTemperature) {
                    add(Toggle(R.string.settings_toggle_skin_all_day, R.string.settings_skin_all_day_explained, settings.skinAllDay, Icons.Outlined.WbSunny, actions.onSkinAllDay))
                }
                if (state.spo2) add(Toggle(R.string.settings_toggle_spo2, R.string.settings_spo2_explained, settings.spo2AtNight, Icons.Outlined.Bloodtype, actions.onSpo2AtNight))
            }
            RecordingPage.WORKOUTS -> {
                add(Toggle(R.string.settings_toggle_auto_pause, R.string.settings_auto_pause_explained, settings.autoPause, Icons.Outlined.PauseCircle, actions.onAutoPause))
                add(Toggle(R.string.settings_toggle_gps_saver, R.string.settings_gps_saver_explained, settings.gpsSaver, Icons.Outlined.BatterySaver, actions.onGpsSaver))
                add(Toggle(R.string.settings_toggle_auto_detect, R.string.settings_auto_detect_explained, settings.autoDetect, Icons.AutoMirrored.Outlined.DirectionsWalk, actions.onAutoDetect))
                // Starting by itself follows detecting.
                if (settings.autoDetect) add(Toggle(R.string.settings_toggle_auto_start, R.string.settings_auto_start_explained, settings.autoStartWorkout, Icons.Outlined.PlayCircle, actions.onAutoStartWorkout))
                add(Toggle(R.string.settings_toggle_running_dynamics, R.string.settings_running_dynamics_explained, settings.runningDynamics, Icons.AutoMirrored.Outlined.DirectionsRun, actions.onRunningDynamics))
                if (state.sweatLoss) add(Toggle(R.string.settings_toggle_sweat, R.string.settings_sweat_loss_explained, settings.sweatLoss, Icons.Outlined.WaterDrop, actions.onSweatLoss))
                // A debuggable build only: the files are read with adb's run-as, which a release build refuses.
                if (state.rawMotion) add(Toggle(R.string.settings_toggle_record_motion, R.string.settings_record_motion_explained, settings.recordMotion, Icons.Outlined.Sensors, actions.onRecordMotion))
            }
            RecordingPage.SOURCES -> {
                if (state.motion) add(Toggle(R.string.settings_toggle_platform_motion, R.string.settings_platform_motion_explained, settings.platformMotion, Icons.Outlined.Vibration, actions.onPlatformMotion))
            }
        }
    }

/** The first page: a row for each page this watch has, with how many of its switches are on, or the source in use. */
private fun TransformingLazyColumnScope.pageRows(
    settings: WatchPreferences,
    state: RecordingSettingsUiState,
    spec: TransformationSpec,
    actions: RecordingSettingsActions,
    onOpen: (RecordingPage) -> Unit,
) {
    RecordingPage.entries.filter { shown(it, state) }.forEach { page ->
        val switches = toggles(page, settings, state, actions)
        val source = state.heartRateChoices.firstOrNull { it.id == settings.heartRateSource }
        item {
            val summary = when {
                page == RecordingPage.SOURCES && source != null -> stringResource(source.label)
                else -> stringResource(R.string.settings_page_on, switches.count { it.checked }, switches.size)
            }
            Button(
                onClick = { onOpen(page) },
                label = { Text(stringResource(page.title)) },
                secondaryLabel = { SecondaryLabel(summary) },
                icon = { Icon(page.icon, contentDescription = null) },
                colors = ButtonDefaults.filledTonalButtonColors(),
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                transformation = SurfaceTransformation(spec),
            )
        }
    }
}

/** One page's rows: its note, its sources and its switches. */
private fun TransformingLazyColumnScope.pageItems(
    page: RecordingPage,
    settings: WatchPreferences,
    state: RecordingSettingsUiState,
    spec: TransformationSpec,
    actions: RecordingSettingsActions,
    showInfo: (Int, Int) -> Unit,
) {
    when (page) {
        RecordingPage.SLEEP -> {
            item { Line(stringResource(R.string.settings_sleep_note)) }
            // Above the grants the platform's refusal stops: what happened, and the way out on this watch.
            if (state.skin || state.spo2) refusedNote(state)
        }
        RecordingPage.SOURCES -> {
            state.sourcesNote?.let { note -> item { Line(stringResource(note)) } }
            refusedNote(state)
            sourceSetting(spec, state.heartRateChoices, settings.heartRateSource, R.string.settings_heart_rate_source_explained, Icons.Outlined.FavoriteBorder, showInfo, actions.onHeartRateSource)
            sourceSetting(spec, state.hrvChoices, settings.hrvSource, R.string.settings_hrv_source_explained, Icons.Outlined.Insights, showInfo, actions.onHrvSource)
        }
        else -> Unit
    }
    toggles(page, settings, state, actions).forEach {
        toggle(spec, it, showInfo)
        // The hours follow their switch.
        if (it.label == R.string.settings_toggle_move_reminder && it.checked) moveHoursRow(spec, settings.moveHours, actions.onMoveHours)
    }
    if (page == RecordingPage.WORKOUTS) poolLength(spec, settings.poolLengthMetres, showInfo, actions.onPoolLength)
}

/** The hours and days of the move reminder, which opens their screen ([MoveHoursRoute]). */
private fun TransformingLazyColumnScope.moveHoursRow(spec: TransformationSpec, hours: MoveHours, onClick: () -> Unit) {
    item {
        val summary = stringResource(R.string.settings_move_hours_summary, hours.startHour, hours.endHour, hours.days.size)
        Button(
            onClick = onClick,
            label = { Text(stringResource(R.string.settings_move_hours)) },
            secondaryLabel = { SecondaryLabel(summary) },
            icon = { Icon(Icons.Outlined.Schedule, contentDescription = null) },
            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
        )
    }
}

/** The pool a swim is in: a tap steps to the next length, a long press opens what it does. */
private fun TransformingLazyColumnScope.poolLength(spec: TransformationSpec, metres: Int, showInfo: (Int, Int) -> Unit, onChoose: (Int) -> Unit) {
    item {
        val lengths = Preferences.POOL_LENGTHS
        Button(
            onClick = { onChoose(lengths[(lengths.indexOf(metres) + 1) % lengths.size]) },
            onLongClick = { showInfo(R.string.settings_pool_length, R.string.settings_pool_length_explained) },
            onLongClickLabel = stringResource(R.string.settings_setting_info),
            label = { Text(stringResource(R.string.settings_pool_length)) },
            secondaryLabel = { SecondaryLabel(stringResource(R.string.settings_pool_length_metres, metres)) },
            icon = { Icon(Icons.Outlined.Pool, contentDescription = null) },
            colors = ButtonDefaults.filledTonalButtonColors(),
            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
        )
    }
}

private fun TransformingLazyColumnScope.refusedNote(state: RecordingSettingsUiState) {
    state.refusedNote?.let { note -> item { Line(stringResource(note), MaterialTheme.colorScheme.error) } }
}

/** A source's setting: a button that names the source in use and steps to the next of [choices], its long press opens what it does; nothing without any. */
private fun TransformingLazyColumnScope.sourceSetting(
    spec: TransformationSpec,
    choices: List<SourceChoice>,
    chosen: MeasurementSource,
    @StringRes explained: Int,
    icon: ImageVector,
    showInfo: (Int, Int) -> Unit,
    onChoose: (SourceChoice) -> Unit,
) {
    val current = choices.firstOrNull { it.id == chosen } ?: choices.firstOrNull() ?: return
    item {
        Button(
            onClick = { nextChoice(choices, current.id)?.let(onChoose) },
            onLongClick = { showInfo(current.label, explained) },
            onLongClickLabel = stringResource(R.string.settings_setting_info),
            label = { Text(stringResource(current.label)) },
            icon = { Icon(icon, contentDescription = null) },
            colors = ButtonDefaults.filledTonalButtonColors(),
            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
        )
    }
}

/**
 * One setting that is on or off: the switch switches it, a tap on its text opens what it does,
 * as the phone's info button does.
 */
private fun TransformingLazyColumnScope.toggle(spec: TransformationSpec, setting: Toggle, showInfo: (Int, Int) -> Unit) {
    item {
        SplitSwitchButton(
            checked = setting.checked,
            onCheckedChange = setting.onChange,
            toggleContentDescription = stringResource(setting.label),
            onContainerClick = { showInfo(setting.label, setting.explained) },
            containerClickLabel = stringResource(R.string.settings_setting_info),
            label = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(setting.icon, contentDescription = null, modifier = Modifier.padding(end = 6.dp).size(20.dp))
                    Text(stringResource(setting.label))
                }
            },
            secondaryLabel = setting.note?.let { note -> { SecondaryLabel(stringResource(note)) } },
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

@WearPreviews
@Composable
private fun RecordingSettingsSleepPagePreview() {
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
                RecordingPage.SLEEP,
            )
        }
    }
}
