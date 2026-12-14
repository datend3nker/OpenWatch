package tech.mmarca.openwatch.features.monitors.omron

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import tech.mmarca.openwatch.core.presentation.resolve
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncUiState
import tech.mmarca.openwatch.devices.omron.OmronReading
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.features.device.R as DeviceR
import tech.mmarca.openwatch.features.watches.SyncOutcomeSummary
import tech.mmarca.openwatch.features.watches.WatchDevicePanel
import tech.mmarca.openwatch.features.watches.toScreenError
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.OpenWatchOutlinedButton
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.components.SwitchCard
import tech.mmarca.openwatch.ui.components.formatDeviceTime
import tech.mmarca.openwatch.ui.theme.OpenWatchTheme
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * The Omron half of the device destination: the only place that knows the panel's ViewModel.
 * It reads the kept readings again whenever a sync starts or ends, and draws [content] with
 * the panel.
 */
@Composable
fun OmronMonitorPanelRoute(
    device: BleSensorDevice,
    sync: DeviceSyncUiState,
    onSync: () -> Unit,
    onAllowSyncGrants: (Set<String>) -> Unit,
    viewModel: OmronMonitorPanelViewModel = hiltViewModel(),
    content: @Composable (WatchDevicePanel) -> Unit,
) {
    val readings by viewModel.readings.collectAsStateWithLifecycle()
    val automatic by viewModel.automatic.collectAsStateWithLifecycle()
    val import by viewModel.import.collectAsStateWithLifecycle()
    LaunchedEffect(sync.isSyncingDevice(device.id), device.lastSyncedAt) { viewModel.refresh() }
    content(
        omronMonitorPanel(
            device = device,
            sync = sync,
            readings = readings,
            automatic = automatic,
            import = import,
            onSync = onSync,
            onAllowSyncGrants = onAllowSyncGrants,
            onAutomaticChange = viewModel::setAutomatic,
            onImportEarlier = viewModel::importEarlier,
        ),
    )
}

/**
 * The panel: the sync under the header, the monitor's last readings after it, and in the Device
 * section the switch for the sync a reading starts, where a watch has its schedule.
 */
internal fun omronMonitorPanel(
    device: BleSensorDevice,
    sync: DeviceSyncUiState,
    readings: List<OmronReadingRow>,
    automatic: Boolean,
    import: OmronImportState,
    onSync: () -> Unit,
    onAllowSyncGrants: (Set<String>) -> Unit,
    onAutomaticChange: (Boolean) -> Unit,
    onImportEarlier: () -> Unit,
) = WatchDevicePanel(
    afterHeader = {
        OmronSyncCard(device, sync, onSync, onAllowSyncGrants)
        OmronReadingsCard(readings)
        // A sync rewrites what is kept: the two take turns.
        OmronEarlierCard(readings, import, enabled = !sync.isSyncingDevice(device.id), onImportEarlier, onAllowSyncGrants)
    },
    afterSchedule = {
        SwitchCard(
            title = stringResource(R.string.omron_automatic_title),
            checked = automatic,
            onCheckedChange = onAutomaticChange,
            body = stringResource(R.string.omron_automatic_body),
        )
    },
)

/** What a sync does, when the last one was, what it wrote and what it waits for, and the button. */
@Composable
private fun OmronSyncCard(
    device: BleSensorDevice,
    sync: DeviceSyncUiState,
    onSync: () -> Unit,
    onAllowGrants: (Set<String>) -> Unit,
) {
    val syncingThis = sync.isSyncingDevice(device.id)
    OpenWatchCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(text = stringResource(R.string.omron_sync_body), style = MaterialTheme.typography.bodyMedium)
            val syncedAt = device.lastSyncedAt
            Text(
                text = if (syncedAt == null) {
                    stringResource(DeviceR.string.settings_watch_never_synced)
                } else {
                    stringResource(DeviceR.string.settings_watch_last_synced, formatDeviceTime(syncedAt))
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            sync.lastFor(device.id)?.let { SyncOutcomeSummary(it, onAllowGrants) }
            sync.failureFor(device.id)?.toScreenError().resolve()?.let { message ->
                Text(text = message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            OpenWatchOutlinedButton(
                onClick = onSync,
                // One sync at a time for this monitor; another device may sync beside it.
                enabled = !syncingThis,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (syncingThis) {
                    CircularProgressIndicator(modifier = Modifier.size(ButtonIconSize), strokeWidth = ProgressStroke)
                    Spacer(modifier = Modifier.width(Spacing.sm))
                    Text(stringResource(R.string.omron_syncing))
                } else {
                    Icon(imageVector = Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
                    Spacer(modifier = Modifier.width(Spacing.sm))
                    Text(stringResource(R.string.omron_sync_now))
                }
            }
        }
    }
}

/** The monitor's memory as last read, the newest reading first. */
@Composable
private fun OmronReadingsCard(readings: List<OmronReadingRow>) {
    SectionHeader(stringResource(R.string.omron_readings_section))
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (readings.isEmpty()) {
                Text(
                    text = stringResource(R.string.omron_readings_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(Spacing.lg),
                )
            }
            readings.forEachIndexed { index, reading ->
                if (index > 0) HorizontalDivider()
                OmronReadingItem(reading)
            }
        }
    }
}

/**
 * The readings from before the monitor was added, which no sync writes: the offer to save those
 * the monitor put a time on, and how the last such import ended. Nothing while there is neither.
 */
@Composable
private fun OmronEarlierCard(
    readings: List<OmronReadingRow>,
    import: OmronImportState,
    enabled: Boolean,
    onImport: () -> Unit,
    onAllowGrants: (Set<String>) -> Unit,
) {
    val waiting = readings.count { it.canBeImported }
    if (waiting == 0 && import.result == null && !import.running) return
    OpenWatchCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            if (waiting > 0 || import.running) {
                Text(text = stringResource(R.string.omron_earlier_body), style = MaterialTheme.typography.bodyMedium)
            }
            when (val result = import.result) {
                is DeviceSyncResult.Succeeded -> SyncOutcomeSummary(result, onAllowGrants)
                is DeviceSyncResult.Failed -> {
                    result.partial?.let { SyncOutcomeSummary(it, onAllowGrants) }
                    result.failure.toScreenError().resolve()?.let { message ->
                        Text(text = message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                null -> Unit
            }
            if (waiting > 0 || import.running) {
                OpenWatchOutlinedButton(
                    onClick = onImport,
                    enabled = enabled && !import.running,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (import.running) {
                        CircularProgressIndicator(modifier = Modifier.size(ButtonIconSize), strokeWidth = ProgressStroke)
                        Spacer(modifier = Modifier.width(Spacing.sm))
                    }
                    Text(pluralStringResource(R.plurals.omron_earlier_import, waiting, waiting))
                }
            }
        }
    }
}

/** One reading: its pressures and pulse, when it was taken, what the monitor flagged, and why it was not written when it was not. */
@Composable
private fun OmronReadingItem(reading: OmronReadingRow) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.omron_reading_pressure, reading.systolicMmHg, reading.diastolicMmHg) + "  ·  " +
                stringResource(R.string.omron_reading_pulse, reading.pulseBpm),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Text(
            text = reading.at?.let { formatDeviceTime(it) } ?: stringResource(R.string.omron_reading_time_unknown),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for (flag in reading.flags()) {
            Text(text = stringResource(flag), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        reading.state.note()?.let { note ->
            Text(text = stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What the monitor flagged on a reading, each as its sentence. */
internal fun OmronReadingRow.flags(): List<Int> = listOfNotNull(
    R.string.omron_flag_irregular_pulse.takeIf { irregularPulse },
    R.string.omron_flag_body_movement.takeIf { bodyMovement },
    R.string.omron_flag_cuff_loose.takeIf { cuffLoose },
)

/** Why a reading is not in Health Connect; null for one that was handed on. */
internal fun OmronReading.State.note(): Int? = when (this) {
    OmronReading.State.TAKEN -> null
    OmronReading.State.BEFORE_PAIRING -> R.string.omron_reading_before_pairing
    OmronReading.State.UNDATED -> R.string.omron_reading_undated
}

@Preview(showBackground = true)
@Composable
private fun OmronReadingsPreview() {
    OpenWatchTheme {
        Column {
            OmronReadingsCard(
                listOf(
                    OmronReadingRow(128, 82, 64, Instant.parse("2026-12-14T06:30:07Z"), OmronReading.State.TAKEN, true, false, false),
                    OmronReadingRow(121, 79, 61, null, OmronReading.State.UNDATED, false, true, false),
                    OmronReadingRow(134, 88, 70, Instant.parse("2026-12-10T19:02:00Z"), OmronReading.State.BEFORE_PAIRING, false, false, true),
                ),
            )
        }
    }
}

private val ButtonIconSize = 18.dp
private val ProgressStroke = 2.dp
