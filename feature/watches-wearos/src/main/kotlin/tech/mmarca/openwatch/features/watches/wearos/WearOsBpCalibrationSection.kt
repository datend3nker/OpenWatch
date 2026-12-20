package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * The cuff comparison's bookkeeping: whether the watch's pulse-wave log is on, how many cuff readings have a
 * pulse-wave window beside them and whether that is a calibration. Counts and a date; no blood pressure is shown
 * or estimated, the pairs are only collected.
 */
@Composable
internal fun WearOsBpCalibrationSection(state: BpCalibrationUiState, pulseWaveLogOn: Boolean?) {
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
                    state.complete -> stringResource(R.string.settings_watch_wearos_bp_valid_until, date(state.validUntilMillis))
                    else -> stringResource(R.string.settings_watch_wearos_bp_incomplete, state.required)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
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
