package tech.mmarca.openwatch.features.watches.huawei

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToLong
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.ScreenErrorContent
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.components.formatDeviceTime
import tech.mmarca.openwatch.ui.theme.Spacing

@Composable
fun HuaweiBandDataRoute(viewModel: HuaweiBandDataViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    HuaweiBandDataScreen(state)
}

/** What the band measures that Health Connect has no type for: its stress, its nights' figures, its reading of the mood, its altitude through the day, its checks of the rhythm. */
@Composable
fun HuaweiBandDataScreen(state: HuaweiBandDataUiState, modifier: Modifier = Modifier) {
    when {
        state.isLoading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        state.error != null -> ScreenErrorContent(screenError = state.error, modifier = modifier.padding(Spacing.lg))
        state.isEmpty -> Box(modifier.fillMaxSize().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.huawei_data_empty),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        else -> Column(
            modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            state.stress?.let { StressCard(it) }
            state.night?.let { NightCard(it) }
            state.mood?.let { MoodCard(it) }
            state.altitude?.let { AltitudeCard(it) }
            state.rhythm?.let { RhythmCard(it) }
        }
    }
}

@Composable
private fun StressCard(stress: HuaweiStressSummary) {
    SectionHeader(stringResource(R.string.huawei_data_stress))
    OpenWatchCard {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Figure(
                stringResource(R.string.huawei_data_stress_latest),
                stress.latestLevel?.let { stringResource(R.string.huawei_data_stress_value_level, stress.latest, stringResource(stressLevel(it))) }
                    ?: stress.latest.toString(),
            )
            if (stress.todayCount > 0) {
                Figure(
                    pluralStringResource(R.plurals.huawei_data_stress_today, stress.todayCount, stress.todayCount),
                    stringResource(R.string.huawei_data_stress_today_value, stress.todayAverage ?: 0, stress.todayHighest ?: 0),
                )
            }
            Note(stringResource(R.string.huawei_data_measured_at, formatDeviceTime(stress.at)))
        }
    }
}

@Composable
private fun NightCard(night: HuaweiNightSummary) {
    SectionHeader(stringResource(R.string.huawei_data_night))
    OpenWatchCard {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            night.score?.let { Figure(stringResource(R.string.huawei_data_sleep_score), it.toString()) }
            night.efficiency?.let { Figure(stringResource(R.string.huawei_data_sleep_efficiency), stringResource(R.string.huawei_data_percent, it)) }
            night.latencyMinutes?.let { Figure(stringResource(R.string.huawei_data_sleep_latency), pluralStringResource(R.plurals.huawei_data_minutes, it.toInt(), it)) }
            night.wakeCount?.let { Figure(stringResource(R.string.huawei_data_wake_count), it.toString()) }
            night.breathingDisturbances?.let {
                Figure(stringResource(R.string.huawei_data_breathing_disturbances), stringResource(R.string.huawei_data_per_hour, it))
            }
            night.apneaRisk?.let { Figure(stringResource(R.string.huawei_data_apnea), stringResource(apneaRisk(it))) }
            Note(stringResource(R.string.huawei_data_night_ended, formatDeviceTime(night.endedAt)))
        }
    }
}

@Composable
private fun MoodCard(mood: HuaweiMoodSummary) {
    SectionHeader(stringResource(R.string.huawei_data_mood))
    OpenWatchCard {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Figure(stringResource(R.string.huawei_data_mood_latest), stringResource(moodState(mood.state)))
            Note(stringResource(R.string.huawei_data_measured_at, formatDeviceTime(mood.at)))
        }
    }
}

@Composable
private fun RhythmCard(rhythm: HuaweiRhythmSummary) {
    SectionHeader(stringResource(R.string.huawei_data_rhythm))
    OpenWatchCard {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Figure(stringResource(R.string.huawei_data_rhythm_latest), stringResource(rhythmFinding(rhythm.finding)))
            Note(stringResource(R.string.huawei_data_measured_at, formatDeviceTime(rhythm.at)))
            Note(stringResource(R.string.huawei_data_rhythm_note))
        }
    }
}

@Composable
private fun AltitudeCard(altitude: HuaweiAltitudeSummary) {
    SectionHeader(stringResource(R.string.huawei_data_altitude))
    OpenWatchCard {
        Column(Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Figure(stringResource(R.string.huawei_data_stress_latest), height(altitude.latestCentimetres, altitude.imperial))
            val lowest = altitude.todayLowest
            val highest = altitude.todayHighest
            if (altitude.todayCount > 0 && lowest != null && highest != null) {
                Figure(
                    pluralStringResource(R.plurals.huawei_data_stress_today, altitude.todayCount, altitude.todayCount),
                    stringResource(R.string.huawei_data_altitude_range, height(lowest, altitude.imperial), height(highest, altitude.imperial)),
                )
            }
            Note(stringResource(R.string.huawei_data_measured_at, formatDeviceTime(altitude.at)))
            Note(stringResource(R.string.huawei_data_altitude_note))
        }
    }
}

/** [centimetres] in whole metres, or in whole feet when [imperial]. */
@Composable
private fun height(centimetres: Long, imperial: Boolean): String =
    if (imperial) {
        stringResource(R.string.huawei_data_feet, (centimetres / CENTIMETRES_A_FOOT).roundToLong())
    } else {
        stringResource(R.string.huawei_data_metres, (centimetres / CENTIMETRES_A_METRE).roundToLong())
    }

private const val CENTIMETRES_A_FOOT = 30.48
private const val CENTIMETRES_A_METRE = 100.0

@Composable
private fun Figure(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The word for a stress level, 1 relaxed to 4 high. */
internal fun stressLevel(level: Long): Int = when (level) {
    1L -> R.string.huawei_data_stress_relaxed
    2L -> R.string.huawei_data_stress_mild
    3L -> R.string.huawei_data_stress_moderate
    else -> R.string.huawei_data_stress_high
}

private fun apneaRisk(level: Long): Int = when (level) {
    1L -> R.string.huawei_data_apnea_low
    2L -> R.string.huawei_data_apnea_mild
    3L -> R.string.huawei_data_apnea_moderate
    else -> R.string.huawei_data_apnea_high
}

private fun rhythmFinding(finding: Long): Int = when (finding) {
    1L -> R.string.huawei_data_rhythm_normal
    2L -> R.string.huawei_data_rhythm_premature
    3L -> R.string.huawei_data_rhythm_afib
    4L -> R.string.huawei_data_rhythm_afib_risk
    5L -> R.string.huawei_data_rhythm_premature_risk
    else -> R.string.huawei_data_mood_unknown
}

private fun moodState(state: Long): Int = when (state) {
    1L -> R.string.huawei_data_mood_unpleasant
    2L -> R.string.huawei_data_mood_calm
    3L -> R.string.huawei_data_mood_pleasant
    else -> R.string.huawei_data_mood_unknown
}
