package tech.mmarca.openwatch.wear.features.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import java.time.DayOfWeek
import java.time.format.TextStyle
import tech.mmarca.openwatch.wear.MoveHours
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.ui.components.SecondaryLabel
import tech.mmarca.openwatch.wear.ui.components.listContentPadding
import tech.mmarca.openwatch.wear.ui.preview.WearPreviews
import tech.mmarca.openwatch.wear.ui.theme.OpenWatchWearTheme

/** The move reminder's hours, `recording_settings/move_hours`, over the recording settings' ViewModel. */
@Composable
internal fun MoveHoursRoute() {
    val context = LocalContext.current
    val viewModel = viewModel { RecordingSettingsViewModel.create(context) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    MoveHoursScreen(state.settings?.moveHours ?: return, viewModel::changeMoveHours)
}

/** The start and the end, an hour on per tap and back on a long press, and a switch per weekday. */
@Composable
internal fun MoveHoursScreen(hours: MoveHours, onChange: ((MoveHours) -> MoveHours) -> Unit) {
    val listState = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val locale = LocalConfiguration.current.locales[0]
    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                ) { Text(stringResource(R.string.settings_move_hours)) }
            }
            listOf(
                Triple(R.string.settings_move_hours_from, hours.startHour, MoveHours::stepStart),
                Triple(R.string.settings_move_hours_until, hours.endHour, MoveHours::stepEnd),
            ).forEach { (label, hour, step) ->
                item {
                    Button(
                        onClick = { onChange { step(it, 1) } },
                        onLongClick = { onChange { step(it, -1) } },
                        onLongClickLabel = stringResource(R.string.settings_move_hours_earlier),
                        label = { Text(stringResource(label)) },
                        secondaryLabel = { SecondaryLabel(stringResource(R.string.settings_move_hours_hour, hour)) },
                        icon = { Icon(Icons.Outlined.Schedule, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                    )
                }
            }
            DayOfWeek.entries.forEach { day ->
                item {
                    SwitchButton(
                        checked = day in hours.days,
                        onCheckedChange = { onChange { it.toggle(day) } },
                        label = { Text(day.getDisplayName(TextStyle.FULL_STANDALONE, locale)) },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                        transformation = SurfaceTransformation(spec),
                    )
                }
            }
        }
    }
}

@WearPreviews
@Composable
private fun MoveHoursScreenPreview() {
    OpenWatchWearTheme {
        AppScaffold {
            MoveHoursScreen(MoveHours(), onChange = {})
        }
    }
}
