package tech.mmarca.openwatch.wear.features.metric

import tech.mmarca.healthcalculations.insights.TrainingLoadVerdict
import tech.mmarca.openwatch.wear.ui.components.SecondaryLabel
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import tech.mmarca.openwatch.wear.MetricKind
import tech.mmarca.openwatch.wear.MetricUiState
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.SampleStats
import tech.mmarca.openwatch.wear.SleepNight
import tech.mmarca.openwatch.wear.SleepStage
import tech.mmarca.openwatch.wear.UnitSystem
import tech.mmarca.openwatch.wear.MetricTile
import tech.mmarca.openwatch.wear.ui.components.BarChart
import tech.mmarca.openwatch.wear.ui.components.BarSegment
import tech.mmarca.openwatch.wear.ui.components.LegendRow
import tech.mmarca.openwatch.wear.ui.components.MetricValueRow
import tech.mmarca.openwatch.wear.ui.components.Sparkline
import tech.mmarca.openwatch.wear.ui.components.StackedBar
import tech.mmarca.openwatch.wear.ui.components.formatHoursMinutes
import tech.mmarca.openwatch.wear.ui.components.formatMetricValue
import tech.mmarca.openwatch.wear.ui.components.formatMinuteOfDay
import tech.mmarca.openwatch.wear.ui.components.listContentPadding
import tech.mmarca.openwatch.wear.ui.components.metricUnitLabel
import tech.mmarca.openwatch.wear.ui.preview.SampleData
import tech.mmarca.openwatch.wear.ui.preview.WearPreviews
import tech.mmarca.openwatch.wear.ui.theme.Emphasis
import tech.mmarca.openwatch.wear.ui.theme.HeartZoneColors
import tech.mmarca.openwatch.wear.ui.theme.OpenWatchWearTheme
import tech.mmarca.openwatch.wear.ui.theme.color
import tech.mmarca.openwatch.wearlink.WearLinkEntry

private val ChartHeight = 44.dp
private val SectionPadding = 12.dp

/**
 * One screen for every metric. The first screenful is the overview: the
 * value, and a goal ring where the metric has a goal. Scrolling on brings
 * today's chart, the latest entries made on the watch, the stats and the
 * last days. A section without data is left out rather than drawn empty.
 */
@Composable
fun MetricDetailScreen(
    metric: MetricTile,
    state: MetricUiState,
    unitSystem: UnitSystem,
    restingHeartRate: Double? = null,
    sleepStages: Map<SleepStage, Double> = emptyMap(),
    sleepNight: SleepNight? = null,
    /** Starts a spot measurement of this metric; null when the watch cannot measure it. */
    onMeasure: (() -> Unit)? = null,
    /** The entries made on the watch, of every type; the five newest of this metric's are listed. */
    entries: List<WearLinkEntry> = emptyList(),
) {
    val listState = rememberTransformingLazyColumnState()
    val unit = stringResource(metricUnitLabel(metric, unitSystem))
    val bpmUnit = stringResource(R.string.unit_bpm)
    val is24Hour = android.text.format.DateFormat.is24HourFormat(androidx.compose.ui.platform.LocalContext.current)
    val stats = remember(metric, state, restingHeartRate) { metricStats(metric, state, restingHeartRate) }
    val recent = remember(metric, entries) { recentEntries(entries, metric, LocalDate.now(), ZoneId.systemDefault()) }
    // The bar and the legend read the same shares, so they split the same total.
    val zoneShares = remember(state.zoneTime) { HeartZoneDisplay.timeShares(state.zoneTime) }

    ScreenScaffold(scrollState = listState) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = listContentPadding(contentPadding)) {
            item {
                MetricHero(metric = metric, state = state, unit = unit, unitSystem = unitSystem)
            }
            if (metric == MetricTile.CARDIO_LOAD) {
                item {
                    SecondaryLabel(
                        state.trainingVerdict?.let { stringResource(it.label) }
                            ?: pluralStringResource(R.plurals.training_days_needed, state.trainingDaysNeeded, state.trainingDaysNeeded),
                    )
                }
            }
            if (onMeasure != null) {
                item {
                    Button(
                        onClick = onMeasure,
                        label = { Text(stringResource(R.string.measure_now)) },
                        icon = { Icon(metric.icon, contentDescription = null, tint = metric.accentColor) },
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (metric == MetricTile.SLEEP && sleepNight != null) {
                sleepNightRows(sleepNight, bpmUnit, is24Hour).takeIf { it.isNotEmpty() }?.let { rows ->
                    item { ListSubHeader { Text(stringResource(R.string.detail_sleep_night)) } }
                    rows.forEach { (label, value) -> item { StatRow(label = stringResource(label), value = value, unit = "") } }
                }
            }
            if (metric == MetricTile.SLEEP && sleepStages.isNotEmpty()) {
                item { ListSubHeader { Text(stringResource(R.string.detail_sleep_stages)) } }
                item {
                    BreakdownSection(
                        rows = SleepStage.entries.map { stage ->
                            BreakdownRow(
                                color = stage.color,
                                label = stringResource(stage.label),
                                value = formatHoursMinutes(sleepStages[stage] ?: 0.0),
                                share = (sleepStages[stage] ?: 0.0).toFloat(),
                            )
                        },
                    )
                }
            }
            // A chart of one bar or one point shows nothing the headline does not.
            val todayPoints = when (metric.kind) {
                MetricKind.CUMULATIVE -> state.today.size
                MetricKind.SAMPLED -> state.line.sumOf { it.size }
            }
            if (todayPoints >= 2) {
                item { ListSubHeader { Text(stringResource(R.string.detail_today)) } }
                item {
                    val chartModifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SectionPadding)
                        .height(ChartHeight)
                    when (metric.kind) {
                        MetricKind.CUMULATIVE -> BarChart(state.today, metric.accentColor, chartModifier)
                        MetricKind.SAMPLED -> Sparkline(state.line, metric.accentColor, chartModifier)
                    }
                }
            }
            if (zoneShares.isNotEmpty()) {
                item { ListSubHeader { Text(stringResource(R.string.detail_heart_zones)) } }
                item {
                    BreakdownSection(
                        rows = zoneShares.mapIndexed { zone, share ->
                            BreakdownRow(
                                color = HeartZoneColors[zone],
                                label = stringResource(HeartZoneDisplay.labels[zone]),
                                value = stringResource(R.string.percent_value, (share * 100).roundToInt()),
                                share = share,
                            )
                        },
                    )
                }
            }
            recentEntryItems(recent, metric, unitSystem, unit)
            items(stats) { stat ->
                StatRow(
                    label = stringResource(stat.label),
                    value = formatMetricValue(metric, stat.value, unitSystem),
                    unit = unit,
                )
            }
            val week = weekSlots(state.week)
            if (week.isNotEmpty()) {
                // Always the whole week: on a watch new to the metric the days before its first reading are empty tracks.
                item { ListSubHeader { Text(pluralStringResource(R.plurals.detail_last_days, week.size, week.size)) } }
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = SectionPadding)
                            // Room to scroll the weekday row up off the round screen's edge, where its ends are clipped.
                            .padding(bottom = WeekBottomPadding),
                    ) {
                        BarChart(
                            values = week,
                            color = metric.accentColor,
                            highlightLast = true,
                            track = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = Emphasis.subtle),
                            // A total is drawn from zero; a level from a floor near its range, or its days all look alike.
                            fromZero = metric.kind == MetricKind.CUMULATIVE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(ChartHeight),
                        )
                        state.weekEnd?.let { DayLabels(count = week.size, lastDay = it) }
                    }
                }
            }
            if (state.current == null && state.today.isEmpty() && state.week.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.detail_no_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricHero(
    metric: MetricTile,
    state: MetricUiState,
    unit: String,
    unitSystem: UnitSystem,
) {
    val goal = state.goal?.takeIf { it > 0 }
    val content: @Composable () -> Unit = {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = metric.icon,
                contentDescription = stringResource(metric.label),
                tint = metric.accentColor,
                modifier = Modifier.size(20.dp),
            )
            MetricValueRow(
                value = state.current?.let { formatMetricValue(metric, it, unitSystem) },
                unit = unit,
                valueStyle = MaterialTheme.typography.displaySmall,
            )
            if (goal != null) {
                Text(
                    text = stringResource(R.string.metric_goal, formatMetricValue(metric, goal, unitSystem)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (goal == null) {
        Box(modifier = Modifier.padding(vertical = 8.dp)) { content() }
    } else {
        Box(modifier = Modifier.size(136.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { ((state.current ?: 0.0) / goal).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxSize(),
                colors = ProgressIndicatorDefaults.colors(
                    indicatorColor = metric.accentColor,
                    trackColor = metric.accentColor.copy(alpha = Emphasis.subtle),
                ),
            )
            content()
        }
    }
}

/** The night's lines, label and value, for the facts the phone sent; a fact it left out has no line. */
private fun sleepNightRows(night: SleepNight, bpmUnit: String, is24Hour: Boolean): List<Pair<Int, String>> = buildList {
    night.inBedMinutes?.let { add(R.string.sleep_in_bed to formatHoursMinutes(it.toDouble())) }
    night.asleepMinutes?.let { add(R.string.sleep_asleep to formatHoursMinutes(it.toDouble())) }
    night.awakeMinutes?.let { add(R.string.sleep_awake to formatHoursMinutes(it.toDouble())) }
    if (night.bedtimeMinute != null && night.wakeMinute != null) {
        add(R.string.sleep_bed_wake to "${formatMinuteOfDay(night.bedtimeMinute, is24Hour)} – ${formatMinuteOfDay(night.wakeMinute, is24Hour)}")
    }
    night.deepRemPercent?.let { add(R.string.sleep_deep_rem to "$it %") }
    night.restingBpm?.let { add(R.string.sleep_resting_heart_rate to "$it $bpmUnit") }
}

private data class BreakdownRow(val color: Color, val label: String, val value: String, val share: Float)

/** A stacked bar with one legend line per part, for heart rate zones and sleep stages. */
@Composable
private fun BreakdownSection(rows: List<BreakdownRow>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SectionPadding),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        StackedBar(
            segments = rows.map { BarSegment(it.share, it.color) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp),
        )
        rows.forEach { LegendRow(color = it.color, label = it.label, value = it.value) }
    }
}

@Composable
private fun StatRow(label: String, value: String, unit: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SectionPadding, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        MetricValueRow(value = value, unit = unit, valueStyle = MaterialTheme.typography.titleMedium)
    }
}

/**
 * Narrow weekday names for the [count] days that end on [lastDay], the day
 * the bars above were read on: the labels move on with the bars, not with a
 * clock read when the screen was opened.
 */
@Composable
private fun DayLabels(count: Int, lastDay: LocalDate) {
    val labels = remember(count, lastDay) { weekdayLabels(lastDay, count, Locale.getDefault()) }
    Row(modifier = Modifier.fillMaxWidth()) {
        labels.forEach { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Under the week chart, the last item of the page: a seven-letter row is as wide as the round screen allows there. */
private val WeekBottomPadding = 16.dp

/** Days the week chart draws, today last. */
private const val WEEK_SLOTS = 7

/**
 * The [week]'s values in [WEEK_SLOTS] slots, oldest first: the days before a metric's first reading
 * come in empty, so one day of data reads as one day of a week rather than a lone bar. Empty stays empty.
 */
internal fun weekSlots(week: List<Double?>): List<Double?> =
    if (week.isEmpty()) week else List((WEEK_SLOTS - week.size).coerceAtLeast(0)) { null } + week

/** The narrow weekday names of the [count] days that end on [lastDay], oldest first. */
internal fun weekdayLabels(lastDay: LocalDate, count: Int, locale: Locale): List<String> =
    List(count) { index -> lastDay.minusDays((count - 1 - index).toLong()).dayOfWeek.getDisplayName(TextStyle.NARROW, locale) }

internal data class MetricStat(@param:StringRes val label: Int, val value: Double)

/**
 * The stats that make sense for the metric's kind, from the data that is
 * there. A sampled metric's low, average and high are those of its samples
 * ([MetricUiState.todayStats]) where the chart's points are not the samples.
 * A cumulative metric's daily average is over the days that are over and
 * have data: today is still filling up, and 300 steps by breakfast would
 * halve the average of a 9 000 step yesterday. The best day may be today.
 */
internal fun metricStats(metric: MetricTile, state: MetricUiState, restingHeartRate: Double?): List<MetricStat> =
    buildList {
        if (metric == MetricTile.HEART_RATE && restingHeartRate != null) {
            add(MetricStat(R.string.stat_resting, restingHeartRate))
        }
        when (metric.kind) {
            MetricKind.SAMPLED -> {
                val stats = state.todayStats
                    ?: state.today.takeIf { it.isNotEmpty() }?.let { SampleStats(it.min(), it.average(), it.max()) }
                if (stats != null) {
                    add(MetricStat(R.string.stat_low, stats.low))
                    stats.average?.let { add(MetricStat(R.string.stat_average, it)) }
                    add(MetricStat(R.string.stat_high, stats.high))
                }
            }
            MetricKind.CUMULATIVE -> {
                val goal = state.goal
                if (goal != null) {
                    add(MetricStat(R.string.stat_remaining, (goal - (state.current ?: 0.0)).coerceAtLeast(0.0)))
                }
                // The week's last entry is today.
                val finished = state.week.dropLast(1).filterNotNull()
                if (finished.isNotEmpty()) add(MetricStat(R.string.stat_daily_average, finished.average()))
                state.week.filterNotNull().maxOrNull()?.let { add(MetricStat(R.string.stat_best_day, it)) }
            }
        }
    }

@WearPreviews
@Composable
private fun MetricDetailScreenGoalPreview() {
    OpenWatchWearTheme {
        AppScaffold {
            MetricDetailScreen(MetricTile.STEPS, SampleData.metrics.getValue(MetricTile.STEPS), UnitSystem.METRIC)
        }
    }
}

@WearPreviews
@Composable
private fun MetricDetailScreenSampledPreview() {
    OpenWatchWearTheme {
        AppScaffold {
            MetricDetailScreen(
                MetricTile.HEART_RATE,
                SampleData.metrics.getValue(MetricTile.HEART_RATE),
                UnitSystem.METRIC,
                restingHeartRate = 58.0,
                onMeasure = {},
            )
        }
    }
}

@WearPreviews
@Composable
private fun MetricDetailScreenEmptyPreview() {
    OpenWatchWearTheme {
        AppScaffold {
            MetricDetailScreen(MetricTile.ELEVATION, MetricUiState(), UnitSystem.METRIC)
        }
    }
}

@WearPreviews
@Composable
private fun MetricDetailScreenSleepPreview() {
    OpenWatchWearTheme {
        AppScaffold {
            MetricDetailScreen(
                MetricTile.SLEEP,
                SampleData.metrics.getValue(MetricTile.SLEEP),
                UnitSystem.METRIC,
                sleepStages = SampleData.sleepStages,
            )
        }
    }
}

private val TrainingLoadVerdict.label: Int
    get() = when (this) {
        TrainingLoadVerdict.DETRAINING -> R.string.training_detraining
        TrainingLoadVerdict.STEADY -> R.string.training_steady
        TrainingLoadVerdict.BUILDING -> R.string.training_building
        TrainingLoadVerdict.SPIKE -> R.string.training_spike
    }
