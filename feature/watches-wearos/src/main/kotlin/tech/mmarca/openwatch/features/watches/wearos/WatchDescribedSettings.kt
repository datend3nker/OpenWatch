package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import tech.mmarca.openwatch.core.ui.R as UiR
import tech.mmarca.openwatch.ui.components.InfoButton
import tech.mmarca.openwatch.ui.components.SwitchRow
import tech.mmarca.openwatch.ui.theme.Spacing
import tech.mmarca.openwatch.wearlink.WearLinkSettings
import tech.mmarca.openwatch.wearlink.WearLinkSettings.Control

/**
 * The settings the watch has the phone show, drawn as the watch describes them: grouped under its
 * areas in its order, each with its words, its control and, behind an info button, what it does.
 * Nothing here names a setting, so a setting a newer watch app adds shows without a phone update.
 */
@Composable
internal fun WatchDescribedSettings(settings: List<WearLinkSettings.Setting>, busy: Boolean, onSet: (key: String, value: String) -> Unit) {
    settings.groupBy { it.area }.forEach { (area, inArea) ->
        Text(
            text = area,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.md, bottom = Spacing.xs),
        )
        inArea.forEach { setting -> DescribedSetting(setting, enabled = !busy, onSet = onSet) }
    }
}

@Composable
private fun DescribedSetting(setting: WearLinkSettings.Setting, enabled: Boolean, onSet: (String, String) -> Unit) {
    val info = setting.info.ifEmpty { null }
    val note = setting.note.ifEmpty { null }
    when (val control = setting.control) {
        is Control.Switch -> SwitchRow(
            title = setting.title,
            body = note,
            info = info,
            checked = setting.value == control.on,
            enabled = enabled,
            contentPadding = DescribedSettingPadding,
            onCheckedChange = { onSet(setting.key, if (it) control.on else control.off) },
        )
        is Control.Choice -> Column(modifier = Modifier.fillMaxWidth().padding(DescribedSettingPadding)) {
            SettingTitle(setting.title, info)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                control.options.forEach { option ->
                    FilterChip(
                        selected = setting.value == option.value,
                        onClick = { if (setting.value != option.value) onSet(setting.key, option.value) },
                        label = { Text(option.label) },
                        enabled = enabled,
                    )
                }
            }
            note?.let { NoteText(it) }
        }
        is Control.Number -> NumberSetting(setting, control, info, note, enabled, onSet)
    }
}

/**
 * A number the watch takes within [Control.Number.min]..[Control.Number.max]: a field and a button
 * to send it. Where the watch allows none, an empty field sends its value for none.
 */
@Composable
private fun NumberSetting(
    setting: WearLinkSettings.Setting,
    control: Control.Number,
    info: String?,
    note: String?,
    enabled: Boolean,
    onSet: (String, String) -> Unit,
) {
    val shown = setting.value.takeIf { it != control.none?.value }.orEmpty()
    var text by remember(setting.value) { mutableStateOf(shown) }
    val value = if (text.isEmpty()) control.none?.value else text.toIntOrNull()?.takeIf { it in control.min..control.max }?.toString()
    Column(modifier = Modifier.fillMaxWidth().padding(DescribedSettingPadding)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { typed -> text = typed.filter(Char::isDigit).take(control.max.toString().length) },
                label = { Text(setting.title) },
                placeholder = control.none?.let { none -> { Text(none.label) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.weight(1f),
            )
            info?.let { InfoButton(title = setting.title, info = it) }
            TextButton(onClick = { value?.let { onSet(setting.key, it) } }, enabled = enabled && value != null && text != shown) {
                Text(stringResource(UiR.string.action_save))
            }
        }
        note?.let { NoteText(it) }
    }
}

@Composable
private fun SettingTitle(title: String, info: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        info?.let { InfoButton(title = title, info = it) }
    }
}

@Composable
private fun NoteText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val DescribedSettingPadding = PaddingValues(horizontal = Spacing.lg, vertical = Spacing.xs)
