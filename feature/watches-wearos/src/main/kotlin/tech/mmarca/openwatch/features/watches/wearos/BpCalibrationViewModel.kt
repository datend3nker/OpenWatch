package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.signal.CuffPulseWavePairing
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.devices.wearos.calibration.BpCalibrationPairs
import tech.mmarca.openwatch.devices.wearos.calibration.BpPairsCsv
import tech.mmarca.openwatch.navigation.DeviceDetail

/** Where the pairing of cuff readings with the watch's pulse-wave windows stands: counts and dates, never a blood pressure. */
@Immutable
data class BpCalibrationUiState(
    val pairs: Int = 0,
    val required: Int = CuffPulseWavePairing.REQUIRED_PAIRS,
    val complete: Boolean = false,
    /** Thirty days after the newest pair; null with none. */
    val validUntilMillis: Long? = null,
    val expired: Boolean = false,
    val loaded: Boolean = false,
)

/**
 * The collection half of the cuff comparison for one Wear OS watch: pairs each new cuff reading with the window
 * nearest to it ([BpCalibrationPairs]) whenever the panel opens, and, in a debug build, writes the pairs' CSV.
 */
@HiltViewModel
class BpCalibrationViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val calibration: BpCalibrationPairs,
    private val csv: BpPairsCsv,
    private val dispatchers: DispatcherProvider,
) : ViewModel() {

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val state = MutableStateFlow(BpCalibrationUiState())
    val uiState: StateFlow<BpCalibrationUiState> = state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val next = withContext(dispatchers.io) {
                val pairs = calibration.refresh(deviceId)
                csv.write(pairs)
                val status = calibration.status(deviceId)
                BpCalibrationUiState(
                    pairs = status.pairs,
                    required = status.required,
                    complete = status.complete,
                    validUntilMillis = status.validUntilMillis,
                    expired = status.expired,
                    loaded = true,
                )
            }
            state.value = next
        }
    }
}
