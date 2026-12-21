package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import tech.mmarca.healthcalculations.signal.CuffEstimateStatus
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * The cuff comparison's bookkeeping: whether the watch's pulse-wave log is on, how many cuff readings have a
 * pulse-wave window beside them and whether that is a calibration. Counts and a date; no blood pressure is shown
 * or estimated, the pairs are only collected.
 */
@Composable
internal fun WearOsBpCalibrationSection(
    state: BpCalibrationUiState,
    pulseWaveLogOn: Boolean?,
    onRequest: () -> Unit,
    manual: ManualCuffUiState = ManualCuffUiState(),
    onManualAdd: () -> Unit = {},
    onManualDelete: (Long) -> Unit = {},
) {
    SectionHeader(stringResource(R.string.settings_watch_wearos_bp_section))
    OpenWatchCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                text = stringResource(
                    when (pulseWaveLogOn) {
                        true -> R.string.settings_watch_wearos_bp_log_on
                        false -> R.string.settings_watch_wearos_bp_log_off
                        null -> R.string.settings_watch_wearos_bp_log_unknown
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = stringResource(R.string.settings_watch_wearos_bp_pairs, state.pairs, state.required),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = when {
                    state.expired -> stringResource(R.string.settings_watch_wearos_bp_expired, date(state.validUntilMillis))
                    state.complete -> stringResource(R.string.settings_watch_wearos_bp_set_valid_until, date(state.validUntilMillis))
                    else -> stringResource(R.string.settings_watch_wearos_bp_incomplete, state.required)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                text = when (state.estimate.status) {
                    CuffEstimateStatus.NOT_ENOUGH_PAIRS ->
                        stringResource(R.string.settings_watch_wearos_bp_estimate_pairs, state.estimate.validPairs, state.estimate.requiredPairs)
                    CuffEstimateStatus.NOT_VALIDATED -> stringResource(R.string.settings_watch_wearos_bp_estimate_not_validated, state.estimate.validPairs)
                    CuffEstimateStatus.VALIDATED -> stringResource(R.string.settings_watch_wearos_bp_estimate_validated, state.estimate.validPairs)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (state.estimate.lowConfidencePairs > 0) {
                Text(
                    text = stringResource(R.string.settings_watch_wearos_bp_low_confidence, state.estimate.lowConfidencePairs),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (state.requested) {
                Text(text = stringResource(R.string.settings_watch_wearos_bp_requested), style = MaterialTheme.typography.bodyMedium)
            }
            if (state.requestFailed) {
                Text(
                    text = stringResource(R.string.settings_watch_wearos_bp_request_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (state.requestSupported) {
                OutlinedButton(onClick = onRequest, enabled = !state.requesting) {
                    Text(stringResource(R.string.settings_watch_wearos_bp_start))
                }
            }
            ManualCuffReadingsBlock(manual, onAdd = onManualAdd, onDelete = onManualDelete)
            Text(
                text = stringResource(R.string.settings_watch_wearos_bp_explained),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun date(millis: Long?): String =
    if (millis == null) "" else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
