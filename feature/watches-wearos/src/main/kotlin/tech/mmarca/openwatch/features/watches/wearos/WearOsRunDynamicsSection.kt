package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.theme.Spacing
import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute

/** The watch's runs with their dynamics: a row for each run, the open one drawn as a chart for each figure. */
@Composable
internal fun WearOsRunDynamicsSection(state: WearOsRunDynamicsUiState, onToggle: (Long) -> Unit) {
    if (state.runs.isEmpty()) return
    SectionHeader(stringResource(R.string.settings_watch_wearos_dynamics_section))
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
            state.runs.forEachIndexed { index, run ->
                if (index > 0) HorizontalDivider()
                RunRow(run, onToggle)
                if (state.openMillis == run.startMillis) RunCharts(run)
            }
            Text(
                text = stringResource(R.string.settings_watch_wearos_dynamics_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            )
        }
    }
}

@Composable
private fun RunRow(run: RunDynamicsRun, onToggle: (Long) -> Unit) {
    val time = Instant.ofEpochMilli(run.startMillis).atZone(ZoneId.systemDefault())
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle(run.startMillis) }
            .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
    ) {
        Text(
            text = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(time),
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            text = stringResource(
                R.string.settings_watch_wearos_dynamics_summary,
                run.minutes.size,
                Math.round(run.cadence),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A figure of [WearLinkDynamicsMinute] as a chart: its name, its unit, and how a minute gives it. */
private class Figure(val label: Int, val unit: Int, val value: (WearLinkDynamicsMinute) -> Float?)

private val FIGURES = listOf(
    Figure(R.string.settings_watch_wearos_dynamics_cadence, R.string.settings_watch_wearos_dynamics_unit_spm) { it.cadence10 / 10f },
    Figure(R.string.settings_watch_wearos_dynamics_contact, R.string.settings_watch_wearos_dynamics_unit_ms) { it.contact10?.div(10f) },
    Figure(R.string.settings_watch_wearos_dynamics_flight, R.string.settings_watch_wearos_dynamics_unit_ms) { it.flight10?.div(10f) },
    Figure(R.string.settings_watch_wearos_dynamics_impact, R.string.settings_watch_wearos_dynamics_unit_g) { it.impact100 / 100f },
    Figure(R.string.settings_watch_wearos_dynamics_variation, R.string.settings_watch_wearos_dynamics_unit_percent) { it.stepCv10 / 10f },
    Figure(R.string.settings_watch_wearos_dynamics_swing, R.string.settings_watch_wearos_dynamics_unit_degrees) { it.swing10?.div(10f) },
    Figure(R.string.settings_watch_wearos_dynamics_tilt, R.string.settings_watch_wearos_dynamics_unit_degrees) { it.tilt10?.div(10f) },
    Figure(R.string.settings_watch_wearos_dynamics_contact_asymmetry, R.string.settings_watch_wearos_dynamics_unit_percent) { it.contactAsymmetry10?.div(10f) },
    Figure(R.string.settings_watch_wearos_dynamics_impact_asymmetry, R.string.settings_watch_wearos_dynamics_unit_percent) { it.impactAsymmetry10?.div(10f) },
)

@Composable
private fun RunCharts(run: RunDynamicsRun) {
    val first = run.minutes.first().epochMillis
    val seconds = run.minutes.map { (it.epochMillis - first) / 1_000f }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        for (figure in FIGURES) {
            val values = run.minutes.map(figure.value)
            // A figure the watch could not work out for a run (no contact time without the right sensor) has no chart.
            if (values.none { it != null }) continue
            DynamicsChart(stringResource(figure.label), stringResource(figure.unit), seconds, values)
        }
    }
}

/** A line over the run's time, with the figure's lowest, mean and highest above it; a minute without a value breaks the line. */
@Composable
internal fun DynamicsChart(label: String, unit: String, seconds: List<Float>, values: List<Float?>) {
    val known = values.filterNotNull()
    val low = known.min()
    val high = known.max()
    val mean = known.average().toFloat()
    val line = MaterialTheme.colorScheme.primary
    val guide = MaterialTheme.colorScheme.outlineVariant
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelLarge)
            Text(
                text = "${format(mean)} $unit",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            val span = (high - low).takeIf { it > 0f } ?: 1f
            val width = (seconds.last() - seconds.first()).takeIf { it > 0f } ?: 1f
            val pad = STROKE
            fun x(i: Int) = (seconds[i] - seconds.first()) / width * size.width
            fun y(v: Float) = pad + (1f - (v - low) / span) * (size.height - 2 * pad)
            drawLine(guide, Offset(0f, y(mean)), Offset(size.width, y(mean)), strokeWidth = 1f)
            val path = Path()
            var drawing = false
            values.forEachIndexed { i, v ->
                if (v == null) {
                    drawing = false
                    return@forEachIndexed
                }
                if (drawing) path.lineTo(x(i), y(v)) else path.moveTo(x(i), y(v))
                drawing = true
                // A run of one minute is a dot, which a path of one point does not draw.
                if (known.size == 1) drawCircle(line, STROKE, Offset(x(i), y(v)))
            }
            drawPath(path, line, style = Stroke(width = STROKE))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(format(low), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(format(high), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun format(value: Float): String = String.format(Locale.getDefault(), "%.1f", value)

private val CHART_HEIGHT = 72.dp
private const val STROKE = 4f
