package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import tech.mmarca.openwatch.data.repository.contract.WearOsRunDynamicsSource
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute

/** One run's dynamics, minute by minute, as the watch worked them out. */
@Immutable
data class RunDynamicsRun(
    /** The start of the run, which names it. */
    val startMillis: Long,
    val minutes: List<WearLinkDynamicsMinute>,
) {
    /** The run's mean cadence in steps a minute, weighted by the steps each minute counted. */
    val cadence: Float
        get() = minutes.sumOf { it.cadence10 * it.steps.toLong() }.toFloat() / (10f * minutes.sumOf { it.steps })
}

/** The Wear OS panel's run dynamics: this watch's runs, newest first, and the one opened. */
@Immutable
data class WearOsRunDynamicsUiState(
    val runs: List<RunDynamicsRun> = emptyList(),
    /** The run shown with its charts, by its start; null for none. */
    val openMillis: Long? = null,
)

/** The runs of [minutes] (in order of time), newest first. */
internal fun runsOf(minutes: List<WearLinkDynamicsMinute>): List<RunDynamicsRun> =
    minutes.groupBy { it.workoutStartMillis }
        .map { (start, run) -> RunDynamicsRun(start, run.sortedBy { it.epochMillis }) }
        .sortedByDescending { it.startMillis }

@HiltViewModel
class WearOsRunDynamicsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    source: WearOsRunDynamicsSource,
) : ViewModel() {

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val opened = MutableStateFlow<Long?>(null)

    val uiState: StateFlow<WearOsRunDynamicsUiState> = combine(
        source.observe(deviceId, System.currentTimeMillis() - TimeUnit.DAYS.toMillis(RECENT_DAYS)),
        opened,
    ) { minutes, open -> WearOsRunDynamicsUiState(runsOf(minutes).take(MAX_RUNS), open) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MILLIS), WearOsRunDynamicsUiState())

    fun toggle(startMillis: Long) {
        opened.value = startMillis.takeIf { opened.value != it }
    }

    private companion object {
        const val STOP_MILLIS = 5_000L
        const val RECENT_DAYS = 90L
        const val MAX_RUNS = 20
    }
}
