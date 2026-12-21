package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * What to do before a pair is measured, as a collapsible list (rest, posture, arm at heart height, nothing 30 minutes
 * before), with the once-only advice to compare both arms: a systolic difference of 10 mmHg or more is a reason to see a doctor.
 */
@Composable
internal fun CuffRestChecklist() {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        TextButton(onClick = { open = !open }, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(stringResource(R.string.settings_watch_wearos_bp_rest_title), style = MaterialTheme.typography.titleSmall)
                Icon(
                    imageVector = if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                    contentDescription = stringResource(
                        if (open) R.string.settings_watch_wearos_bp_rest_hide else R.string.settings_watch_wearos_bp_rest_show,
                    ),
                )
            }
        }
        if (open) {
            Text(stringResource(R.string.settings_watch_wearos_bp_rest_items), style = MaterialTheme.typography.bodyMedium)
            Text(
                text = stringResource(R.string.settings_watch_wearos_bp_rest_both_arms),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
