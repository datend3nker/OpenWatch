package tech.mmarca.openwatch.features.watches.huawei

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import tech.mmarca.openwatch.core.ui.R as UiR
import tech.mmarca.openwatch.devices.huawei.HuaweiActivityReminder
import tech.mmarca.openwatch.devices.huawei.HuaweiBandSettings
import tech.mmarca.openwatch.devices.huawei.HuaweiChoices
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.OptionDropdown
import tech.mmarca.openwatch.ui.components.ScreenColumn
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.components.SwitchRow
import tech.mmarca.openwatch.ui.theme.Spacing

@Composable
fun HuaweiSettingsRoute(viewModel: HuaweiSettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val stress = remember(viewModel) {
        HuaweiStressActions(viewModel::setStress, viewModel::openCalibration, viewModel::startCalibration, viewModel::closeCalibration)
    }
    HuaweiSettingsScreen(
        state,
        onChange = viewModel::update,
        onAccountInput = viewModel::updateAccountInput,
        onSaveAccount = viewModel::saveAccount,
        stress = stress,
        onConfirmAccount = viewModel::confirmAccount,
        onCancelAccount = viewModel::cancelAccount,
        onForced = viewModel::setForced,
        quickReplies = remember(viewModel) { HuaweiQuickReplyActions(viewModel::updateQuickRepliesInput, viewModel::saveQuickReplies) },
    )
}

/** The quick replies' field and its Save. */
class HuaweiQuickReplyActions(val onInput: (String) -> Unit = {}, val onSave: () -> Unit = {})

/** A band's own settings, each shown only where the band takes it, each change saved at once. */
@Composable
fun HuaweiSettingsScreen(
    state: HuaweiSettingsUiState,
    onChange: ((HuaweiChoices) -> HuaweiChoices) -> Unit,
    modifier: Modifier = Modifier,
    onAccountInput: (String) -> Unit = {},
    onSaveAccount: () -> Unit = {},
    stress: HuaweiStressActions = HuaweiStressActions(),
    onConfirmAccount: () -> Unit = {},
    onCancelAccount: () -> Unit = {},
    onForced: (Int, Boolean) -> Unit = { _, _ -> },
    quickReplies: HuaweiQuickReplyActions = HuaweiQuickReplyActions(),
) {
    val choices = state.choices
    val takes = state.takes
    ScreenColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm), verticalPadding = Spacing.lg) {
        Hint(stringResource(R.string.huawei_settings_intro))
        Saved(state.saved)
        state.calibration?.let { StressCalibrationDialog(it, stress) }
        Section(R.string.huawei_settings_measuring, state.takesStress || takes.any { it in MEASURING }) {
            Switch(HuaweiBandSettings.AUTO_HEART_RATE in takes, R.string.huawei_settings_heart_rate, R.string.huawei_settings_heart_rate_body, choices.autoHeartRate) { on ->
                onChange { it.copy(autoHeartRate = on) }
            }
            Switch(HuaweiBandSettings.TRU_SLEEP in takes, R.string.huawei_settings_trusleep, R.string.huawei_settings_trusleep_body, choices.truSleep) { on ->
                onChange { it.copy(truSleep = on) }
            }
            Switch(HuaweiBandSettings.AUTO_SPO2 in takes, R.string.huawei_settings_spo2, R.string.huawei_settings_spo2_body, choices.autoSpo2) { on ->
                onChange { it.copy(autoSpo2 = on) }
            }
            if (state.takesStress) StressSetting(choices.autoStress == true, stress)
        }
        Section(R.string.huawei_settings_alerts, takes.any { it in ALERTS }) {
            if (HuaweiBandSettings.HIGH_HEART_RATE_ALERT in takes) {
                Threshold(R.string.huawei_settings_high_hr, HIGH_HEART_RATES, choices.highHeartRateAlert, bpm = true) { value -> onChange { it.copy(highHeartRateAlert = value) } }
            }
            if (HuaweiBandSettings.LOW_HEART_RATE_ALERT in takes) {
                Threshold(R.string.huawei_settings_low_hr, LOW_HEART_RATES, choices.lowHeartRateAlert, bpm = true) { value -> onChange { it.copy(lowHeartRateAlert = value) } }
            }
            if (HuaweiBandSettings.LOW_SPO2_ALERT in takes) {
                Threshold(R.string.huawei_settings_low_spo2, LOW_SPO2, choices.lowSpo2Alert, bpm = false) { value -> onChange { it.copy(lowSpo2Alert = value) } }
            }
            Switch(HuaweiBandSettings.DISCONNECT_ALERT in takes, R.string.huawei_settings_disconnect, R.string.huawei_settings_disconnect_body, choices.disconnectAlert) { on ->
                onChange { it.copy(disconnectAlert = on) }
            }
        }
        if (HuaweiBandSettings.ACTIVITY_REMINDER in takes) MoveReminder(choices.activityReminder) { reminder -> onChange { it.copy(activityReminder = reminder) } }
        Section(R.string.huawei_settings_wearing, takes.any { it in WEARING }) {
            Switch(HuaweiBandSettings.RAISE_TO_WAKE in takes, R.string.huawei_settings_raise, null, choices.raiseToWake) { on -> onChange { it.copy(raiseToWake = on) } }
            Switch(HuaweiBandSettings.WEAR_SIDE in takes, R.string.huawei_settings_left, null, choices.wearLeft) { on -> onChange { it.copy(wearLeft = on) } }
        }
        Section(R.string.huawei_settings_unlisted, state.forcible.isNotEmpty()) {
            Text(
                text = stringResource(R.string.huawei_settings_unlisted_body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
            )
            Switch(HuaweiBandSettings.AUTO_HEART_RATE in state.forcible, R.string.huawei_settings_unlisted_heart_rate, null, HuaweiBandSettings.AUTO_HEART_RATE in state.forced) { on ->
                onForced(HuaweiBandSettings.AUTO_HEART_RATE, on)
            }
            Switch(HuaweiBandSettings.AUTO_SPO2 in state.forcible, R.string.huawei_settings_unlisted_spo2, null, HuaweiBandSettings.AUTO_SPO2 in state.forced) { on ->
                onForced(HuaweiBandSettings.AUTO_SPO2, on)
            }
        }
        if (state.takesQuickReplies) QuickReplies(state, quickReplies)
        Account(state, onAccountInput, onSaveAccount)
        if (state.confirmingAccount) AccountConfirmation(onConfirmAccount, onCancelAccount)
    }
}

/** Before a changed Huawei ID goes: the band asks to erase its data and restart once told it. */
@Composable
private fun AccountConfirmation(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.huawei_settings_account_confirm_title)) },
        text = { Text(stringResource(R.string.huawei_settings_account_confirm_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.huawei_settings_account_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(UiR.string.action_cancel)) } },
    )
}

/** The band's Huawei ID: a field and its Save, as a change has the band ask its wearer. */
@Composable
private fun Account(state: HuaweiSettingsUiState, onInput: (String) -> Unit, onSave: () -> Unit) {
    SectionHeader(stringResource(R.string.huawei_settings_account))
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            OutlinedTextField(
                value = state.accountInput,
                onValueChange = onInput,
                label = { Text(stringResource(R.string.huawei_pair_account_label)) },
                supportingText = { Text(stringResource(R.string.huawei_settings_account_body)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = onSave, enabled = state.accountChanged) { Text(stringResource(UiR.string.action_save)) }
            when (state.accountSaved) {
                HuaweiSettingsSaved.SENT -> Hint(stringResource(R.string.huawei_settings_account_sent))
                HuaweiSettingsSaved.KEPT -> Hint(stringResource(R.string.huawei_settings_account_kept))
                null -> Unit
            }
        }
    }
}

/** The replies the band offers for answering a message: one a line in a field, and its Save. */
@Composable
private fun QuickReplies(state: HuaweiSettingsUiState, actions: HuaweiQuickReplyActions) {
    SectionHeader(stringResource(R.string.huawei_settings_quick_replies))
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            OutlinedTextField(
                value = state.quickRepliesInput,
                onValueChange = actions.onInput,
                label = { Text(stringResource(R.string.huawei_settings_quick_replies)) },
                supportingText = { Text(stringResource(R.string.huawei_settings_quick_replies_body)) },
                minLines = QUICK_REPLY_LINES,
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = actions.onSave, enabled = state.quickRepliesChanged) { Text(stringResource(UiR.string.action_save)) }
            when (state.quickRepliesSaved) {
                HuaweiSettingsSaved.SENT -> Hint(stringResource(R.string.huawei_settings_sent))
                HuaweiSettingsSaved.KEPT -> Hint(stringResource(R.string.huawei_settings_kept))
                null -> Unit
            }
        }
    }
}

@Composable
private fun Section(title: Int, shown: Boolean, content: @Composable () -> Unit) {
    if (!shown) return
    SectionHeader(stringResource(title))
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) { content() }
    }
}

@Composable
private fun Switch(shown: Boolean, title: Int, body: Int?, checked: Boolean, onChange: (Boolean) -> Unit) {
    if (!shown) return
    SwitchRow(title = stringResource(title), checked = checked, onCheckedChange = onChange, body = body?.let { stringResource(it) })
}

/** An alert's threshold, or off. */
@Composable
private fun Threshold(title: Int, values: List<Int>, selected: Int?, bpm: Boolean, onSelect: (Int?) -> Unit) {
    OptionDropdown(
        label = stringResource(title),
        options = listOf(OFF) + values,
        selected = selected ?: OFF,
        optionText = { value ->
            when {
                value == OFF -> stringResource(R.string.huawei_settings_off)
                bpm -> stringResource(R.string.huawei_settings_bpm, value)
                else -> stringResource(R.string.huawei_settings_percent, value)
            }
        },
        enabled = true,
        onSelect = { value -> onSelect(value?.takeIf { it != OFF }) },
        allowNone = false,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoveReminder(reminder: HuaweiActivityReminder?, onChange: (HuaweiActivityReminder?) -> Unit) {
    SectionHeader(stringResource(R.string.huawei_settings_sitting))
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
            SwitchRow(
                title = stringResource(R.string.huawei_settings_sitting),
                checked = reminder != null,
                onCheckedChange = { on -> onChange(if (on) HuaweiActivityReminder.OFF else null) },
                body = stringResource(R.string.huawei_settings_sitting_body),
            )
            if (reminder == null) return@Column
            Column(modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Hint(stringResource(R.string.huawei_settings_sitting_after))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    SITTING_INTERVALS.forEach { minutes ->
                        FilterChip(
                            selected = reminder.intervalMinutes == minutes,
                            onClick = { onChange(reminder.copy(intervalMinutes = minutes)) },
                            label = { Text(pluralStringResource(R.plurals.huawei_settings_minutes, minutes, minutes)) },
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    TimeButton(R.string.huawei_settings_from, reminder.start) { onChange(reminder.copy(start = it)) }
                    TimeButton(R.string.huawei_settings_until, reminder.end) { onChange(reminder.copy(end = it)) }
                }
                Days(reminder.days) { onChange(reminder.copy(days = it)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Days(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    val locale = LocalLocale.current.platformLocale
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        DayOfWeek.entries.forEach { day ->
            FilterChip(
                selected = day in days,
                onClick = { onChange(if (day in days) days - day else days + day) },
                label = { Text(day.getDisplayName(TextStyle.SHORT, locale)) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeButton(label: Int, time: LocalTime, onPick: (LocalTime) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val formatted = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(LocalLocale.current.platformLocale).format(time)
    TextButton(onClick = { picking = true }) { Text(stringResource(label, formatted)) }
    if (!picking) return
    val picker = rememberTimePickerState(initialHour = time.hour, initialMinute = time.minute, is24Hour = DateFormat.is24HourFormat(LocalContext.current))
    TimePickerDialog(
        onDismissRequest = { picking = false },
        title = { Text(stringResource(R.string.huawei_alarms_time)) },
        confirmButton = {
            TextButton(onClick = {
                onPick(LocalTime.of(picker.hour, picker.minute))
                picking = false
            }) { Text(stringResource(UiR.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(UiR.string.action_cancel)) } },
    ) {
        TimePicker(state = picker)
    }
}

@Composable
private fun Saved(saved: HuaweiSettingsSaved?) {
    val text = when (saved) {
        HuaweiSettingsSaved.SENT -> R.string.huawei_settings_sent
        HuaweiSettingsSaved.KEPT -> R.string.huawei_settings_kept
        null -> return
    }
    Text(stringResource(text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Hint(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private const val OFF = 0
private const val QUICK_REPLY_LINES = 4
private val HIGH_HEART_RATES = listOf(100, 110, 120, 130, 140, 150)
private val LOW_HEART_RATES = listOf(40, 45, 50)
private val LOW_SPO2 = listOf(85, 88, 90, 92, 95)
private val SITTING_INTERVALS = listOf(30, 60, 90, 120)

private val MEASURING = setOf(HuaweiBandSettings.AUTO_HEART_RATE, HuaweiBandSettings.TRU_SLEEP, HuaweiBandSettings.AUTO_SPO2)
private val ALERTS = setOf(
    HuaweiBandSettings.HIGH_HEART_RATE_ALERT,
    HuaweiBandSettings.LOW_HEART_RATE_ALERT,
    HuaweiBandSettings.LOW_SPO2_ALERT,
    HuaweiBandSettings.DISCONNECT_ALERT,
)
private val WEARING = setOf(HuaweiBandSettings.RAISE_TO_WAKE, HuaweiBandSettings.WEAR_SIDE)
