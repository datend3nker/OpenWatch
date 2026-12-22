package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.signal.CuffPulseWavePairing
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.data.repository.BleDeviceRepository
import tech.mmarca.openwatch.devices.wearos.WearOsCompanionManager
import tech.mmarca.openwatch.devices.wearos.calibration.BpCalibrationPairs
import tech.mmarca.openwatch.devices.wearos.calibration.BpCalibrationRequest
import tech.mmarca.openwatch.devices.wearos.calibration.BpCalibrationRequestState
import tech.mmarca.openwatch.devices.wearos.calibration.BpEstimateStatus
import tech.mmarca.openwatch.devices.wearos.calibration.BpPairsCsv
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.wearlink.WearLinkBpCalibration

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
    /** The watch announced that it takes the request to start a comparison ([WearLinkBpCalibration.CAP]). */
    val requestSupported: Boolean = false,
    val requested: Boolean = false,
    val requesting: Boolean = false,
    val requestFailed: Boolean = false,
    /** Whether an estimate would be worth showing; counts and a verdict, never a pressure. */
    val estimate: BpEstimateStatus = BpEstimateStatus.NONE,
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
    private val request: BpCalibrationRequest,
    private val deviceRepository: BleDeviceRepository,
    private val companionManager: WearOsCompanionManager,
    private val dispatchers: DispatcherProvider,
) : ViewModel() {

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val state = MutableStateFlow(BpCalibrationUiState())
    val uiState: StateFlow<BpCalibrationUiState> = state.asStateFlow()

    private var expiry: Job? = null

    fun refresh() {
        viewModelScope.launch {
            // A failed read of the windows or the state leaves the card as it was; it is no reason for the process to end.
            val next = try { withContext(dispatchers.io) {
                val pairs = calibration.refresh(deviceId)
                csv.write(pairs)
                val status = calibration.status(deviceId)
                val device = deviceRepository.devices.firstOrNull { it.id == deviceId }
                BpCalibrationUiState(
                    requestSupported = device != null && WearLinkBpCalibration.CAP in companionManager.watchCapabilities(device.address),
                    requested = request.state(deviceId, pairs) == BpCalibrationRequestState.REQUESTED,
                    estimate = calibration.estimateStatus(deviceId),
                    pairs = status.pairs,
                    required = status.required,
                    complete = status.complete,
                    validUntilMillis = status.validUntilMillis,
                    expired = status.expired,
                    loaded = true,
                )
            } } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                return@launch
            }
            // What a request in flight or just refused says is not this snapshot's to replace.
            state.update { current ->
                current.copy(
                    pairs = next.pairs,
                    required = next.required,
                    complete = next.complete,
                    validUntilMillis = next.validUntilMillis,
                    expired = next.expired,
                    loaded = true,
                    requestSupported = next.requestSupported,
                    requested = if (current.requesting) current.requested else next.requested,
                    estimate = next.estimate,
                )
            }
            scheduleExpiry()
        }
    }

    /**
     * Asks the watch to offer the pulse-wave window ([WearLinkBpCalibration]): the wearer is asked on the watch and
     * nothing is measured until they start it there. The request is kept, and the card says so, only once the watch
     * took it; an unconfirmed one leaves nothing behind.
     */
    fun requestCalibration() {
        if (state.value.requesting) return
        val device = deviceRepository.devices.firstOrNull { it.id == deviceId } ?: return
        state.update { it.copy(requesting = true, requestFailed = false) }
        viewModelScope.launch {
            val taken = try {
                companionManager.setWatchSetting(device.address, device.bluetoothName, WearLinkBpCalibration.KEY, request.value())
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                false
            }
            if (taken) withContext(dispatchers.io) { request.markSent(deviceId) }
            state.update { it.copy(requesting = false, requested = taken, requestFailed = !taken) }
            scheduleExpiry()
        }
    }

    /** The card stops saying a request is open when its time is over, without another visit to the screen. */
    private fun scheduleExpiry() {
        expiry?.cancel()
        expiry = if (state.value.requested) {
            viewModelScope.launch {
                delay(BpCalibrationRequest.REQUEST_MILLIS)
                state.update { it.copy(requested = false) }
            }
        } else {
            null
        }
    }
}
