package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.data.repository.contract.WearOsEcgRepository
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording

/** The Wear OS panel's ECGs: what the phone has of this watch's, and the one opened with its trace. */
@Immutable
data class WearOsEcgUiState(
    val recordings: List<WearLinkEcgRecording> = emptyList(),
    /** The recording shown with its trace, by its first sample; null for none. */
    val openMillis: Long? = null,
    /** The opened recording's trace in millivolts, NaN for a sample not got; null while it loads. */
    val trace: FloatArray? = null,
)

/**
 * The ECGs a sync brought from this watch, newest first. Opening one reads its trace from the
 * database; opening it again closes it.
 */
@HiltViewModel
class WearOsEcgViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: WearOsEcgRepository,
    private val dispatchers: DispatcherProvider,
) : ViewModel() {

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val opened = MutableStateFlow<Pair<Long, FloatArray?>?>(null)

    val uiState: StateFlow<WearOsEcgUiState> = combine(repository.observe(deviceId), opened) { recordings, open ->
        WearOsEcgUiState(recordings, open?.first, open?.second)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MILLIS), WearOsEcgUiState())

    fun toggle(startMillis: Long) {
        if (opened.value?.first == startMillis) {
            opened.value = null
            return
        }
        val recording = uiState.value.recordings.firstOrNull { it.epochMillis == startMillis } ?: return
        opened.value = startMillis to null
        viewModelScope.launch {
            val trace = withContext(dispatchers.io) { repository.trace(deviceId, recording) }
            opened.update { if (it?.first == startMillis) startMillis to trace else it }
        }
    }

    private companion object {
        const val STOP_MILLIS = 5_000L
    }
}
