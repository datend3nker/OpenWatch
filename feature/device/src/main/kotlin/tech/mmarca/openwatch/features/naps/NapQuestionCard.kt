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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import tech.mmarca.openwatch.devices.core.R as DevicesR
import tech.mmarca.openwatch.devices.core.naps.NapCandidate
import tech.mmarca.openwatch.devices.core.naps.NapQuestionNotifier
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * The nap question at the top of Home and the device screen: "Did you sleep from A to B?" with Yes and No and nothing
 * else (no close, no swipe away), the oldest open one first and the next once that is answered; and what a clear nap
 * was taken without the question, with Undo. Nothing is drawn while there is none. The state holder is shared
 * by both places, so an answer anywhere is gone everywhere.
 */
@Composable
fun NapQuestionCard(modifier: Modifier = Modifier, viewModel: NapQuestionViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    NapQuestionContent(
        state = state,
        onAnswer = viewModel::answer,
        onUndo = viewModel::undo,
        modifier = modifier,
    )
}

@Composable
internal fun NapQuestionContent(
    state: NapQuestionState,
    onAnswer: (id: Int, slept: Boolean) -> Unit,
    onUndo: (id: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.question == null && state.taken.isEmpty()) return
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        state.question?.let { question ->
            OpenWatchCard {
                Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    Text(
                        text = NapQuestionNotifier.question(context, question, zone),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.fillMaxWidth()) {
                        Button(onClick = { onAnswer(question.id, true) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(DevicesR.string.nap_question_yes))
                        }
                        FilledTonalButton(onClick = { onAnswer(question.id, false) }, modifier = Modifier.weight(1f)) {
                            Text(stringResource(DevicesR.string.nap_question_no))
                        }
                    }
                }
            }
        }
        state.taken.forEach { taken ->
            OpenWatchCard {
                Row(modifier = Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.sm), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = napTakenText(context, taken, zone),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(vertical = Spacing.md),
                    )
                    TextButton(onClick = { onUndo(taken.id) }) { Text(stringResource(DevicesR.string.nap_auto_undo)) }
                }
            }
        }
    }
}

private fun napTakenText(context: android.content.Context, candidate: NapCandidate, zone: ZoneId): String {
    val format = java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
    return context.getString(DevicesR.string.nap_auto_taken, format.format(candidate.from.atZone(zone)), format.format(candidate.to.atZone(zone)))
}
