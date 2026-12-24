package tech.mmarca.openwatch.features.watches.huawei

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import tech.mmarca.openwatch.core.presentation.joinParts
import tech.mmarca.openwatch.core.presentation.localizedList
import tech.mmarca.openwatch.core.ui.R as UiR
import tech.mmarca.openwatch.devices.huawei.HuaweiAlarm
import tech.mmarca.openwatch.devices.huawei.HuaweiSmartAlarm
import tech.mmarca.openwatch.ui.components.OpenWatchButton
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.OpenWatchOutlinedButton
import tech.mmarca.openwatch.ui.components.ScreenColumn
import tech.mmarca.openwatch.ui.theme.Spacing

/** What the editor is open on: an event alarm at a list position (null: a new one), or the smart alarm. */
sealed interface HuaweiAlarmEdit {
    data class Event(val position: Int?, val alarm: HuaweiAlarm) : HuaweiAlarmEdit
    data class Smart(val alarm: HuaweiSmartAlarm) : HuaweiAlarmEdit
}

@Composable
fun HuaweiAlarmsRoute(viewModel: HuaweiAlarmsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<HuaweiAlarmEdit?>(null) }
    HuaweiAlarmsScreen(
        state = state,
        editing = editing,
        onEditingChange = { editing = it },
        actions = HuaweiAlarmsActions(
            onToggle = viewModel::setEnabled,
            onSave = viewModel::save,
            onDelete = viewModel::delete,
            onSaveSmart = viewModel::saveSmart,
            onSend = viewModel::send,
            onRetry = viewModel::reload,
        ),
    )
}

/** What the alarm screen's controls do. */
class HuaweiAlarmsActions(
    val onToggle: (position: Int, enabled: Boolean) -> Unit,
    val onSave: (position: Int?, alarm: HuaweiAlarm) -> Unit,
    val onDelete: (position: Int) -> Unit,
    val onSaveSmart: (HuaweiSmartAlarm) -> Unit,
    val onSend: () -> Unit,
    val onRetry: () -> Unit,
)

/** A band's alarms: edits stay on the phone until sent, and a send replaces every alarm on the band. */
@Composable
fun HuaweiAlarmsScreen(
    state: HuaweiAlarmsUiState,
    editing: HuaweiAlarmEdit?,
    onEditingChange: (HuaweiAlarmEdit?) -> Unit,
    actions: HuaweiAlarmsActions,
    modifier: Modifier = Modifier,
) {
    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    ScreenColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm), verticalPadding = Spacing.lg) {
        if (state.readFailed) {
            Text(stringResource(R.string.huawei_alarms_read_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            OpenWatchOutlinedButton(onClick = actions.onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.huawei_alarms_retry)) }
            return@ScreenColumn
        }
        Hint(stringResource(if (state.readable) R.string.huawei_alarms_intro else R.string.huawei_alarms_unlisted))
        if (state.alarms.isEmpty()) Text(stringResource(R.string.huawei_alarms_empty), style = MaterialTheme.typography.bodyMedium)
        state.alarms.forEachIndexed { position, alarm ->
            AlarmRow(
                time = alarm.hour to alarm.minute,
                summary = daysText(alarm.days, alarm.name),
                enabled = alarm.enabled,
                editable = !state.sending,
                onOpen = { onEditingChange(HuaweiAlarmEdit.Event(position, alarm)) },
                onToggle = { actions.onToggle(position, it) },
            )
        }
        OpenWatchOutlinedButton(
            onClick = { onEditingChange(HuaweiAlarmEdit.Event(null, HuaweiAlarm(index = 0, enabled = true, hour = 7, minute = 0))) },
            enabled = state.canAdd,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(imageVector = Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(IconSize))
            Spacer(modifier = Modifier.width(Spacing.sm))
            Text(stringResource(R.string.huawei_alarms_add))
        }
        if (state.alarms.size >= state.slots) Hint(stringResource(R.string.huawei_alarms_limit))
        if (state.hasSmart) SmartSection(state, onEditingChange, actions)
        OpenWatchButton(onClick = actions.onSend, enabled = state.canSend, modifier = Modifier.fillMaxWidth()) {
            if (state.sending) {
                CircularProgressIndicator(modifier = Modifier.size(IconSize), strokeWidth = ProgressStroke)
            } else {
                Icon(imageVector = Icons.Outlined.Alarm, contentDescription = null, modifier = Modifier.size(IconSize))
            }
            Spacer(modifier = Modifier.width(Spacing.sm))
            Text(stringResource(R.string.huawei_alarms_send))
        }
        SendStatus(state)
    }
    when (val edit = editing) {
        is HuaweiAlarmEdit.Event -> EventEditor(edit, onEditingChange, actions)
        is HuaweiAlarmEdit.Smart -> SmartEditor(edit.alarm, onEditingChange, actions)
        null -> Unit
    }
}

@Composable
private fun SmartSection(state: HuaweiAlarmsUiState, onEditingChange: (HuaweiAlarmEdit?) -> Unit, actions: HuaweiAlarmsActions) {
    val smart = state.smart ?: HuaweiSmartAlarm(enabled = false, hour = 7, minute = 0)
    Text(stringResource(R.string.huawei_alarms_smart), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Spacing.md))
    Hint(stringResource(R.string.huawei_alarms_smart_body))
    AlarmRow(
        time = smart.hour to smart.minute,
        summary = joinParts(listOf(daysText(smart.days, ""), pluralStringResource(R.plurals.huawei_alarms_window_minutes, smart.windowMinutes, smart.windowMinutes))),
        enabled = smart.enabled,
        editable = !state.sending,
        onOpen = { onEditingChange(HuaweiAlarmEdit.Smart(smart)) },
        onToggle = { actions.onSaveSmart(smart.copy(enabled = it)) },
    )
}

@Composable
private fun AlarmRow(time: Pair<Int, Int>, summary: String, enabled: Boolean, editable: Boolean, onOpen: () -> Unit, onToggle: (Boolean) -> Unit) {
    OpenWatchCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().clickable(enabled = editable, onClick = onOpen).padding(horizontal = Spacing.lg, vertical = Spacing.md),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = timeText(time.first, time.second), style = MaterialTheme.typography.titleLarge)
                Text(text = summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(modifier = Modifier.width(Spacing.md))
            Switch(checked = enabled, onCheckedChange = onToggle, enabled = editable)
        }
    }
}

@Composable
private fun EventEditor(edit: HuaweiAlarmEdit.Event, onEditingChange: (HuaweiAlarmEdit?) -> Unit, actions: HuaweiAlarmsActions) {
    var alarm by remember(edit) { mutableStateOf(edit.alarm) }
    EditorDialog(
        title = stringResource(if (edit.position == null) R.string.huawei_alarms_new else R.string.huawei_alarms_edit),
        time = alarm.hour to alarm.minute,
        onTime = { hour, minute -> alarm = alarm.copy(hour = hour, minute = minute) },
        days = alarm.days,
        onDays = { alarm = alarm.copy(days = it) },
        onDismiss = { onEditingChange(null) },
        onSave = {
            actions.onSave(edit.position, alarm)
            onEditingChange(null)
        },
        onDelete = edit.position?.let { position ->
            {
                actions.onDelete(position)
                onEditingChange(null)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartEditor(initial: HuaweiSmartAlarm, onEditingChange: (HuaweiAlarmEdit?) -> Unit, actions: HuaweiAlarmsActions) {
    var alarm by remember(initial) { mutableStateOf(initial) }
    EditorDialog(
        title = stringResource(R.string.huawei_alarms_smart),
        time = alarm.hour to alarm.minute,
        onTime = { hour, minute -> alarm = alarm.copy(hour = hour, minute = minute) },
        days = alarm.days,
        onDays = { alarm = alarm.copy(days = it) },
        onDismiss = { onEditingChange(null) },
        onSave = {
            actions.onSaveSmart(alarm.copy(enabled = true))
            onEditingChange(null)
        },
        onDelete = null,
    ) {
        Hint(stringResource(R.string.huawei_alarms_window))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            SMART_WINDOWS.forEach { minutes ->
                FilterChip(
                    selected = alarm.windowMinutes == minutes,
                    onClick = { alarm = alarm.copy(windowMinutes = minutes) },
                    label = { Text(pluralStringResource(R.plurals.huawei_alarms_window_minutes, minutes, minutes)) },
                )
            }
        }
    }
}

/** The editor both kinds share: the time, the days, and what a kind adds below them. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditorDialog(
    title: String,
    time: Pair<Int, Int>,
    onTime: (Int, Int) -> Unit,
    days: Set<DayOfWeek>,
    onDays: (Set<DayOfWeek>) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onDelete: (() -> Unit)?,
    extra: @Composable () -> Unit = {},
) {
    var picking by remember { mutableStateOf(false) }
    val locale = LocalLocale.current.platformLocale
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                TextButton(onClick = { picking = true }) {
                    Text(text = timeText(time.first, time.second), style = MaterialTheme.typography.headlineMedium)
                }
                Hint(stringResource(R.string.huawei_alarms_repeat))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    DayOfWeek.entries.forEach { day ->
                        FilterChip(
                            selected = day in days,
                            onClick = { onDays(if (day in days) days - day else days + day) },
                            label = { Text(day.getDisplayName(TextStyle.SHORT, locale)) },
                        )
                    }
                }
                extra()
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text(stringResource(UiR.string.action_save)) } },
        dismissButton = {
            Row {
                onDelete?.let {
                    TextButton(onClick = it) { Text(stringResource(UiR.string.action_delete), color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(UiR.string.action_cancel)) }
            }
        },
    )
    if (picking) {
        val picker = rememberTimePickerState(initialHour = time.first, initialMinute = time.second, is24Hour = DateFormat.is24HourFormat(LocalContext.current))
        TimePickerDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.huawei_alarms_time)) },
            confirmButton = {
                TextButton(onClick = {
                    onTime(picker.hour, picker.minute)
                    picking = false
                }) { Text(stringResource(UiR.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(UiR.string.action_cancel)) } },
        ) {
            TimePicker(state = picker, modifier = Modifier.padding(horizontal = Spacing.xxl))
        }
    }
}

@Composable
private fun SendStatus(state: HuaweiAlarmsUiState) {
    val (text, isError) = when {
        state.sending -> R.string.huawei_alarms_sending to false
        state.sent == HuaweiAlarmsSent.FAILED -> R.string.huawei_alarms_failed to true
        state.sent == HuaweiAlarmsSent.SENT && !state.unsent -> R.string.huawei_alarms_sent to false
        state.unsent -> R.string.huawei_alarms_unsent to false
        else -> return
    }
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun Hint(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun timeText(hour: Int, minute: Int): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(LocalLocale.current.platformLocale).format(LocalTime.of(hour, minute))

/** The days, then the band's name for the alarm when it has one: "Mon, Tue · Gym". */
@Composable
private fun daysText(days: Set<DayOfWeek>, name: String): String {
    val locale = LocalLocale.current.platformLocale
    val repeat = when (days) {
        emptySet<DayOfWeek>() -> stringResource(R.string.huawei_alarms_once)
        DayOfWeek.entries.toSet() -> stringResource(R.string.huawei_alarms_every_day)
        else -> localizedList(DayOfWeek.entries.filter { it in days }.map { it.getDisplayName(TextStyle.SHORT, locale) }, locale)
    }
    return if (name.isBlank()) repeat else joinParts(listOf(repeat, name))
}

/** The wake windows offered, in minutes before the alarm's time. */
private val SMART_WINDOWS = listOf(5, 10, 20, 30)

private val IconSize = 18.dp
private val ProgressStroke = 2.dp
