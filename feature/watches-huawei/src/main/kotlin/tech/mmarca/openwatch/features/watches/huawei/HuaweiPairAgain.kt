package tech.mmarca.openwatch.features.watches.huawei

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tech.mmarca.openwatch.features.device.R as DeviceR
import tech.mmarca.openwatch.features.watches.SyncDetailsDialog
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.OpenWatchOutlinedButton
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * For a band that no longer takes this phone's key, as after it was paired with another app or
 * reset: pairing it again here, in place, so what is kept for it stays. It shows the pairing's
 * steps while they run, and why a try did not finish, with that try's lines to send.
 */
@Composable
internal fun HuaweiPairAgainCard(state: HuaweiPairAgainState, onPairAgain: () -> Unit) {
    OpenWatchCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Text(text = stringResource(R.string.huawei_pair_again_body), style = MaterialTheme.typography.bodyMedium)
            if (state.running) HuaweiPairSteps(state.step)
            state.failure?.let { failure ->
                Text(text = stringResource(failure), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            state.details?.let { report ->
                var shown by remember { mutableStateOf(false) }
                TextButton(onClick = { shown = true }) { Text(stringResource(DeviceR.string.settings_watch_pair_details_show)) }
                if (shown) SyncDetailsDialog(stringResource(DeviceR.string.settings_watch_pair_details_title), report, onDismiss = { shown = false })
            }
            OpenWatchOutlinedButton(onClick = onPairAgain, enabled = !state.running, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.huawei_pair_again))
            }
        }
    }
}
