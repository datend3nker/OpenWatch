package tech.mmarca.openwatch.features.watches.wearos

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import tech.mmarca.openwatch.core.ui.R as UiR
import tech.mmarca.openwatch.devices.wearos.calibration.ManualCuffProblem
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * The hand-entered cuff readings inside the cuff comparison card: the button that opens the entry dialog, the hint on
 * when to enter, and the readings kept with whether each has a watch window within the pairing gap, and a delete.
 */
@Composable
internal fun ManualCuffReadingsBlock(
    state: ManualCuffUiState,
    onAdd: () -> Unit,
    onDelete: (Long) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            text = stringResource(R.string.settings_watch_wearos_bp_manual_steps),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val latest = state.latestWindowPercent
        Text(
            text = when {
                latest == null -> stringResource(R.string.settings_watch_wearos_bp_manual_window_none)
                state.latestWindowGood -> stringResource(R.string.settings_watch_wearos_bp_manual_window_good, latest)
                else -> stringResource(R.string.settings_watch_wearos_bp_manual_window_low, latest)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedButton(onClick = onAdd) { Text(stringResource(R.string.settings_watch_wearos_bp_manual_add)) }
        Text(
            text = stringResource(R.string.settings_watch_wearos_bp_manual_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.entries.isNotEmpty()) {
            Text(stringResource(R.string.settings_watch_wearos_bp_manual_list), style = MaterialTheme.typography.titleSmall)
            state.entries.asReversed().forEach { entry ->
                val time = dateTime(entry.reading.atMillis)
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_watch_wearos_bp_manual_entry, time, entry.reading.systolicMmHg, entry.reading.diastolicMmHg),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = when {
                                !entry.inRange -> stringResource(R.string.settings_watch_wearos_bp_manual_out_of_range)
                                entry.windowPercent == null || entry.gapMinutes == null -> stringResource(R.string.settings_watch_wearos_bp_manual_unpaired)
                                entry.paired -> stringResource(R.string.settings_watch_wearos_bp_manual_paired, entry.windowPercent, entry.gapMinutes)
                                else -> stringResource(R.string.settings_watch_wearos_bp_manual_not_counted, entry.windowPercent, entry.gapMinutes)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onDelete(entry.reading.atMillis) }) {
                        Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.settings_watch_wearos_bp_manual_delete, time))
                    }
                }
            }
        }
    }
}

/** The entry dialog: three number fields and the time of the measurement, which opens a time picker. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManualCuffDialog(
    state: ManualCuffDialogState,
    onSystolic: (String) -> Unit,
    onDiastolic: (String) -> Unit,
    onPulse: (String) -> Unit,
    onTime: (hour: Int, minute: Int) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    val number = KeyboardOptions(keyboardType = KeyboardType.Number)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_watch_wearos_bp_manual_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedTextField(
                    value = state.systolic,
                    onValueChange = onSystolic,
                    label = { Text(stringResource(R.string.settings_watch_wearos_bp_manual_systolic)) },
                    keyboardOptions = number,
                    singleLine = true,
                    isError = state.problem == ManualCuffProblem.SYSTOLIC_RANGE || state.problem == ManualCuffProblem.ORDER,
                )
                OutlinedTextField(
                    value = state.diastolic,
                    onValueChange = onDiastolic,
                    label = { Text(stringResource(R.string.settings_watch_wearos_bp_manual_diastolic)) },
                    keyboardOptions = number,
                    singleLine = true,
                    isError = state.problem == ManualCuffProblem.DIASTOLIC_RANGE || state.problem == ManualCuffProblem.ORDER,
                )
                OutlinedTextField(
                    value = state.pulse,
                    onValueChange = onPulse,
                    label = { Text(stringResource(R.string.settings_watch_wearos_bp_manual_pulse)) },
                    keyboardOptions = number,
                    singleLine = true,
                    isError = state.problem == ManualCuffProblem.PULSE_RANGE,
                )
                OutlinedButton(onClick = { picking = true }) {
                    Text(stringResource(R.string.settings_watch_wearos_bp_manual_time, dateTime(state.atMillis)))
                }
                state.problem?.let {
                    Text(
                        text = stringResource(problemText(it)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (state.replacesEarlier) {
                    Text(stringResource(R.string.settings_watch_wearos_bp_manual_replaces), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text(stringResource(UiR.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.action_cancel)) } },
    )
    if (picking) {
        val zoned = Instant.ofEpochMilli(state.atMillis).atZone(ZoneId.systemDefault())
        val pickerState = rememberTimePickerState(
            initialHour = zoned.hour,
            initialMinute = zoned.minute,
            is24Hour = DateFormat.is24HourFormat(LocalContext.current),
        )
        TimePickerDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.settings_watch_wearos_bp_manual_time_title)) },
            confirmButton = {
                TextButton(onClick = {
                    picking = false
                    onTime(pickerState.hour, pickerState.minute)
                }) { Text(stringResource(UiR.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(UiR.string.action_cancel)) } },
        ) {
            TimePicker(state = pickerState, modifier = Modifier.padding(horizontal = Spacing.xxl))
        }
    }
}

private fun problemText(problem: ManualCuffProblem): Int = when (problem) {
    ManualCuffProblem.SYSTOLIC_RANGE -> R.string.settings_watch_wearos_bp_manual_err_systolic
    ManualCuffProblem.DIASTOLIC_RANGE -> R.string.settings_watch_wearos_bp_manual_err_diastolic
    ManualCuffProblem.ORDER -> R.string.settings_watch_wearos_bp_manual_err_order
    ManualCuffProblem.PULSE_RANGE -> R.string.settings_watch_wearos_bp_manual_err_pulse
    ManualCuffProblem.FUTURE -> R.string.settings_watch_wearos_bp_manual_err_future
}

private fun dateTime(millis: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
