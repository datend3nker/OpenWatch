package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import tech.mmarca.healthcalculations.signal.EcgHeartRate
import tech.mmarca.healthcalculations.signal.EcgTrace
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.theme.Spacing
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording

/**
 * The ECGs recorded on this watch, once a sync brought any: each with its time, heart rate and the
 * description of its rhythm; a tap shows its trace on ECG paper. The newest [ECG_SHOWN] first, the rest
 * a tap away, so the watch's settings below stay near. Nothing when there are none.
 */
@Composable
internal fun WearOsEcgSection(state: WearOsEcgUiState, onToggle: (Long) -> Unit) {
    if (state.recordings.isEmpty()) return
    var showAll by rememberSaveable { mutableStateOf(false) }
    val shown = if (showAll) state.recordings else state.recordings.take(ECG_SHOWN)
    SectionHeader(stringResource(R.string.settings_watch_wearos_ecg_section))
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
            shown.forEachIndexed { index, recording ->
                if (index > 0) HorizontalDivider()
                EcgRow(recording, onToggle)
                if (state.openMillis == recording.epochMillis) {
                    val trace = state.trace
                    if (trace == null) {
                        CircularProgressIndicator(modifier = Modifier.padding(Spacing.lg))
                    } else if (trace.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_watch_wearos_ecg_no_trace),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                        )
                    } else {
                        EcgStrip(trace, recording.sampleRateHz, Modifier.padding(horizontal = Spacing.lg))
                    }
                }
            }
            if (!showAll && state.recordings.size > ECG_SHOWN) {
                TextButton(onClick = { showAll = true }, modifier = Modifier.padding(horizontal = Spacing.sm)) {
                    Text(stringResource(R.string.settings_watch_wearos_ecg_show_all, state.recordings.size))
                }
            }
            Text(
                text = stringResource(R.string.settings_watch_wearos_ecg_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            )
        }
    }
}

/** How many ECGs the section lists before "Show all". */
private const val ECG_SHOWN = 5

@Composable
private fun EcgRow(recording: WearLinkEcgRecording, onToggle: (Long) -> Unit) {
    val time = Instant.ofEpochMilli(recording.epochMillis).atZone(ZoneId.systemDefault())
    Column(
        modifier = Modifier.fillMaxWidth().clickable { onToggle(recording.epochMillis) }
            .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
    ) {
        Text(
            text = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(time),
            style = MaterialTheme.typography.bodyLarge,
        )
        val bpm = recording.bpm
        val rhythm = stringResource(recording.rhythm.label)
        Text(
            text = if (bpm == null) rhythm else pluralStringResource(R.plurals.settings_watch_wearos_ecg_bpm, bpm, bpm, rhythm),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private val EcgHeartRate.Rhythm?.label: Int
    get() = when (this) {
        EcgHeartRate.Rhythm.SINUS_LIKE -> R.string.settings_watch_wearos_ecg_rhythm_sinus_like
        EcgHeartRate.Rhythm.REGULAR -> R.string.settings_watch_wearos_ecg_rhythm_regular
        EcgHeartRate.Rhythm.IRREGULAR -> R.string.settings_watch_wearos_ecg_rhythm_irregular
        EcgHeartRate.Rhythm.UNCLEAR, null -> R.string.settings_watch_wearos_ecg_rhythm_unclear
    }

/**
 * A trace on ECG paper, [EcgPaper.SECONDS_PER_ROW] a row, at 25 mm/s: a small square is 40 ms wide, a
 * large one 200 ms. The trace is flattened and scaled to a typical beat, so its height is relative.
 */
@Composable
internal fun EcgStrip(recorded: FloatArray, sampleRateHz: Int, modifier: Modifier = Modifier) {
    val millivolts = remember(recorded, sampleRateHz) { EcgTrace.flattened(recorded, sampleRateHz) }
    val perRow = EcgPaper.SECONDS_PER_ROW * sampleRateHz
    val rows = (millivolts.size + perRow - 1) / perRow
    val grid = MaterialTheme.colorScheme.error.copy(alpha = 0.25f)
    val line = MaterialTheme.colorScheme.onSurface
    Column(modifier = modifier.fillMaxWidth()) {
        for (row in 0 until rows) {
            val from = row * perRow
            Canvas(Modifier.fillMaxWidth().aspectRatio(EcgPaper.ASPECT)) {
                paper(grid)
                trace(millivolts, from, minOf(from + perRow, millivolts.size), perRow, line)
            }
        }
    }
}

/** The paper's measures, in seconds and millivolts. */
internal object EcgPaper {
    const val SECONDS_PER_ROW = 6

    /** The millivolts a row spans, the baseline at its middle. */
    const val MILLIVOLTS_PER_ROW = 3f

    /** 25 mm/s against 10 mm/mV: a millivolt is as tall as 0.4 s is wide. */
    private const val SECONDS_PER_MILLIVOLT = 0.4f

    const val ASPECT = SECONDS_PER_ROW / (MILLIVOLTS_PER_ROW * SECONDS_PER_MILLIVOLT)

    const val SMALL_SECONDS = 0.04f
    const val LARGE_EVERY = 5
}

private fun DrawScope.paper(color: Color) {
    val small = size.width / (EcgPaper.SECONDS_PER_ROW / EcgPaper.SMALL_SECONDS)
    var i = 0
    var x = 0f
    while (x <= size.width + 0.5f) {
        drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = if (i % EcgPaper.LARGE_EVERY == 0) 2f else 0.5f)
        x += small
        i++
    }
    i = 0
    var y = size.height / 2
    while (y >= -0.5f) {
        val w = if (i % EcgPaper.LARGE_EVERY == 0) 2f else 0.5f
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = w)
        drawLine(color, Offset(0f, size.height - y), Offset(size.width, size.height - y), strokeWidth = w)
        y -= small
        i++
    }
}

private fun DrawScope.trace(millivolts: FloatArray, from: Int, to: Int, perRow: Int, color: Color) {
    val dx = size.width / perRow
    val perMillivolt = size.height / EcgPaper.MILLIVOLTS_PER_ROW
    val half = size.height / 2
    val path = Path()
    var drawing = false
    for (i in from until to) {
        val v = millivolts[i]
        if (v.isNaN()) {
            drawing = false
            continue
        }
        val x = (i - from) * dx
        val y = (half - v * perMillivolt).coerceIn(0f, size.height)
        if (drawing) path.lineTo(x, y) else path.moveTo(x, y)
        drawing = true
    }
    drawPath(path, color, style = Stroke(width = 2f))
}
