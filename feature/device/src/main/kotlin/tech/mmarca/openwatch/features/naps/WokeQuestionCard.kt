package tech.mmarca.openwatch.features.naps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openwatch.devices.core.R as DevicesR
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * "Did you wake up by yourself?" at the top of Home and the device screen, once the wearer has been up a while: Yes and
 * No and nothing else (no close, no swipe away), until one is tapped here, on the watch or on the notification. Nothing is
 * drawn while no night is open. Shares its state with the notification through [tech.mmarca.openwatch.devices.core.woke.WokeQuestionStore].
 */
@Composable
fun WokeQuestionCard(modifier: Modifier = Modifier, viewModel: WokeQuestionViewModel = hiltViewModel()) {
    val open by viewModel.open.collectAsStateWithLifecycle()
    val night = open ?: return
    OpenWatchCard(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Text(text = stringResource(DevicesR.string.woke_question_card), style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Button(onClick = { viewModel.answer(night.day, true) }) { Text(stringResource(DevicesR.string.nap_question_yes)) }
                FilledTonalButton(onClick = { viewModel.answer(night.day, false) }) { Text(stringResource(DevicesR.string.nap_question_no)) }
            }
        }
    }
}
