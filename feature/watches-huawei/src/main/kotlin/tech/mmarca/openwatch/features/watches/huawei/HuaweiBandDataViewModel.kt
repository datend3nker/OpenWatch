package tech.mmarca.openwatch.features.watches.huawei

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.core.presentation.ScreenError
import tech.mmarca.openwatch.data.repository.OpenWatchPreferences
import tech.mmarca.openwatch.data.repository.contract.HuaweiWellnessRepository
import tech.mmarca.openwatch.domain.model.HuaweiWellnessMetric
import tech.mmarca.openwatch.domain.model.HuaweiWellnessSample
import tech.mmarca.openwatch.domain.preferences.UnitSystem
import tech.mmarca.openwatch.navigation.HuaweiBandData

/** The band's stress: the newest reading, and today's readings in brief. */
@Immutable
data class HuaweiStressSummary(
    val latest: Long,
    val latestLevel: Long?,
    val at: Instant,
    val todayCount: Int,
    val todayAverage: Long?,
    val todayHighest: Long?,
)

/** The newest night's figures the band gave, each null where it gave none. */
@Immutable
data class HuaweiNightSummary(
    val endedAt: Instant,
    val score: Long?,
    val efficiency: Long?,
    val latencyMinutes: Long?,
    val wakeCount: Long?,
    val breathingDisturbances: Long?,
    val apneaRisk: Long?,
)

/** The newest reading of the wearer's mood. */
@Immutable
data class HuaweiMoodSummary(val state: Long, val at: Instant)

/** The band's newest check of the pulse's rhythm: its finding ([HuaweiWellnessMetric.ARRHYTHMIA]). */
@Immutable
data class HuaweiRhythmSummary(val finding: Long, val at: Instant)

/** The band's altitude, in centimetres: the newest reading, and today's lowest and highest; shown in feet when [imperial]. */
@Immutable
data class HuaweiAltitudeSummary(
    val latestCentimetres: Long,
    val at: Instant,
    val todayCount: Int,
    val todayLowest: Long?,
    val todayHighest: Long?,
    val imperial: Boolean,
)

@Immutable
data class HuaweiBandDataUiState(
    val isLoading: Boolean = true,
    /** A read that failed, shown as such: never as a band that sent nothing. */
    val error: ScreenError? = null,
    val stress: HuaweiStressSummary? = null,
    val night: HuaweiNightSummary? = null,
    val mood: HuaweiMoodSummary? = null,
    val altitude: HuaweiAltitudeSummary? = null,
    val rhythm: HuaweiRhythmSummary? = null,
) {
    val isEmpty: Boolean get() = stress == null && night == null && mood == null && altitude == null && rhythm == null
}

/** Loads what the route's band measured that Health Connect has no type for. */
@HiltViewModel
class HuaweiBandDataViewModel(
    savedStateHandle: SavedStateHandle,
    private val wellness: HuaweiWellnessRepository,
    private val dispatchers: DispatcherProvider,
    private val clock: Clock,
    private val unitSystem: () -> UnitSystem,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        wellness: HuaweiWellnessRepository,
        dispatchers: DispatcherProvider,
        preferences: OpenWatchPreferences,
    ) : this(savedStateHandle, wellness, dispatchers, Clock.systemDefaultZone(), { preferences.unitSystem })

    private val deviceId: String = savedStateHandle.toRoute<HuaweiBandData>().deviceId

    private val _uiState = MutableStateFlow(HuaweiBandDataUiState())
    val uiState: StateFlow<HuaweiBandDataUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val loaded = withContext(dispatchers.io) { runSuspendCatching { load() } }
            _uiState.value = loaded.getOrElse { HuaweiBandDataUiState(isLoading = false, error = ScreenError.Text(R.string.huawei_data_unreadable)) }
        }
    }

    private suspend fun load(): HuaweiBandDataUiState {
        suspend fun latest(metric: HuaweiWellnessMetric) = wellness.latest(deviceId, metric)
        return HuaweiBandDataUiState(
            isLoading = false,
            stress = stress(),
            night = night(::latest),
            mood = latest(HuaweiWellnessMetric.EMOTION)?.let { HuaweiMoodSummary(it.value, it.end) },
            altitude = altitude(),
            rhythm = latest(HuaweiWellnessMetric.ARRHYTHMIA)?.let { HuaweiRhythmSummary(it.value, it.end) },
        )
    }

    private suspend fun altitude(): HuaweiAltitudeSummary? {
        val latest = wellness.latest(deviceId, HuaweiWellnessMetric.ALTITUDE) ?: return null
        val dayStart = LocalDate.now(clock).atStartOfDay(clock.zone).toInstant()
        val today = wellness.samplesBetween(deviceId, HuaweiWellnessMetric.ALTITUDE, dayStart, dayStart.plus(Duration.ofDays(1))).map { it.value }
        return HuaweiAltitudeSummary(
            latestCentimetres = latest.value,
            at = latest.end,
            todayCount = today.size,
            todayLowest = today.minOrNull(),
            todayHighest = today.maxOrNull(),
            imperial = unitSystem() == UnitSystem.IMPERIAL,
        )
    }

    private suspend fun stress(): HuaweiStressSummary? {
        val latest = wellness.latest(deviceId, HuaweiWellnessMetric.STRESS) ?: return null
        val dayStart = LocalDate.now(clock).atStartOfDay(clock.zone).toInstant()
        val today = wellness.samplesBetween(deviceId, HuaweiWellnessMetric.STRESS, dayStart, dayStart.plus(Duration.ofDays(1))).map { it.value }
        return HuaweiStressSummary(
            latest = latest.value,
            latestLevel = wellness.latest(deviceId, HuaweiWellnessMetric.STRESS_LEVEL)?.takeIf { it.start == latest.start }?.value,
            at = latest.end,
            todayCount = today.size,
            todayAverage = today.takeIf { it.isNotEmpty() }?.let { it.sum() / it.size },
            todayHighest = today.maxOrNull(),
        )
    }

    /** The newest night's figures: those that came with the newest night's score, or the newest of each. */
    private suspend fun night(latest: suspend (HuaweiWellnessMetric) -> HuaweiWellnessSample?): HuaweiNightSummary? {
        val figures = NIGHT_METRICS.associateWith { latest(it) }
        val newest = figures.values.filterNotNull().maxByOrNull { it.end } ?: return null
        fun of(metric: HuaweiWellnessMetric) = figures[metric]?.takeIf { it.start == newest.start || it.end >= newest.start }?.value
        return HuaweiNightSummary(
            endedAt = newest.end,
            score = of(HuaweiWellnessMetric.SLEEP_SCORE),
            efficiency = of(HuaweiWellnessMetric.SLEEP_EFFICIENCY),
            latencyMinutes = of(HuaweiWellnessMetric.SLEEP_LATENCY),
            wakeCount = of(HuaweiWellnessMetric.SLEEP_WAKE_COUNT),
            breathingDisturbances = of(HuaweiWellnessMetric.SLEEP_BREATHING_DISTURBANCES),
            apneaRisk = of(HuaweiWellnessMetric.SLEEP_APNEA),
        )
    }

    private companion object {
        val NIGHT_METRICS = listOf(
            HuaweiWellnessMetric.SLEEP_SCORE,
            HuaweiWellnessMetric.SLEEP_EFFICIENCY,
            HuaweiWellnessMetric.SLEEP_LATENCY,
            HuaweiWellnessMetric.SLEEP_WAKE_COUNT,
            HuaweiWellnessMetric.SLEEP_BREATHING_DISTURBANCES,
            HuaweiWellnessMetric.SLEEP_APNEA,
        )
    }
}
