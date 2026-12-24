package tech.mmarca.openwatch.features.watches.huawei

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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.devices.huawei.HuaweiAlarm
import tech.mmarca.openwatch.devices.huawei.HuaweiAlarmBook
import tech.mmarca.openwatch.devices.huawei.HuaweiAlarms
import tech.mmarca.openwatch.devices.huawei.HuaweiAlarmsService
import tech.mmarca.openwatch.devices.huawei.HuaweiSmartAlarm
import tech.mmarca.openwatch.navigation.HuaweiBandAlarms

/** How the last send ended. */
enum class HuaweiAlarmsSent { SENT, FAILED }

@Immutable
data class HuaweiAlarmsUiState(
    val loading: Boolean = true,
    /** The band's alarms could not be read: nothing is shown as if it had none. */
    val readFailed: Boolean = false,
    val alarms: List<HuaweiAlarm> = emptyList(),
    val smart: HuaweiSmartAlarm? = null,
    val hasSmart: Boolean = false,
    /** Whether the band lists its alarms; one that does not starts from none. */
    val readable: Boolean = true,
    /** The list differs from what the band last had. */
    val unsent: Boolean = false,
    val sending: Boolean = false,
    val sent: HuaweiAlarmsSent? = null,
    /** How many event alarms the band keeps. */
    val slots: Int = HuaweiAlarms.SLOTS,
) {
    val canAdd: Boolean get() = !loading && !readFailed && !sending && alarms.size < slots
    val canSend: Boolean get() = unsent && !sending && !loading && !readFailed
}

/**
 * A band's alarms: read from the band when the screen opens, edited on the phone, and sent as a
 * whole, which replaces every alarm on the band.
 */
@HiltViewModel
class HuaweiAlarmsViewModel internal constructor(
    savedStateHandle: SavedStateHandle,
    private val dispatchers: DispatcherProvider,
    private val readAlarms: suspend (String) -> HuaweiAlarmBook,
    private val writeAlarms: suspend (String, List<HuaweiAlarm>, HuaweiSmartAlarm?) -> Unit,
) : ViewModel() {

    @Inject
    constructor(savedStateHandle: SavedStateHandle, dispatchers: DispatcherProvider, service: HuaweiAlarmsService) :
        this(savedStateHandle, dispatchers, service::read, service::write)

    private val deviceId: String = savedStateHandle.toRoute<HuaweiBandAlarms>().deviceId

    private val _state = MutableStateFlow(HuaweiAlarmsUiState())
    val state: StateFlow<HuaweiAlarmsUiState> = _state.asStateFlow()

    init {
        reload()
    }

    /** Reads the band's alarms again, dropping what was not sent. */
    fun reload() {
        _state.value = HuaweiAlarmsUiState(loading = true)
        viewModelScope.launch(dispatchers.io) {
            runSuspendCatching { readAlarms(deviceId) }
                .onSuccess { book ->
                    _state.value = HuaweiAlarmsUiState(
                        loading = false,
                        alarms = book.alarms,
                        smart = book.smart,
                        hasSmart = book.hasSmart,
                        readable = book.readable,
                        slots = book.slots,
                    )
                }
                .onFailure { _state.value = HuaweiAlarmsUiState(loading = false, readFailed = true) }
        }
    }

    /** Keeps [alarm] at [position] in the list, or adds it in the first free slot when [position] is null. */
    fun save(position: Int?, alarm: HuaweiAlarm) = edit { alarms ->
        if (position == null) {
            val slot = (1.._state.value.slots).firstOrNull { slot -> alarms.none { it.index == slot } } ?: return@edit alarms
            (alarms + alarm.copy(index = slot)).sortedBy { it.index }
        } else {
            alarms.mapIndexed { at, kept -> if (at == position) alarm.copy(index = kept.index) else kept }
        }
    }

    fun delete(position: Int) = edit { alarms -> alarms.filterIndexed { at, _ -> at != position } }

    fun setEnabled(position: Int, enabled: Boolean) = edit { alarms ->
        alarms.mapIndexed { at, kept -> if (at == position) kept.copy(enabled = enabled) else kept }
    }

    fun saveSmart(alarm: HuaweiSmartAlarm) {
        _state.update { it.copy(smart = alarm, unsent = true, sent = null) }
    }

    /** Sends the list, which replaces every alarm on the band. */
    fun send() {
        val sending = _state.value
        if (!sending.canSend) return
        _state.update { it.copy(sending = true, sent = null) }
        viewModelScope.launch(dispatchers.io) {
            val sent = runSuspendCatching { writeAlarms(deviceId, sending.alarms, sending.smart.takeIf { sending.hasSmart }) }.isSuccess
            _state.update {
                it.copy(
                    sending = false,
                    sent = if (sent) HuaweiAlarmsSent.SENT else HuaweiAlarmsSent.FAILED,
                    // An edit made while sending is still to send.
                    unsent = !sent || it.alarms != sending.alarms || it.smart != sending.smart,
                )
            }
        }
    }

    private fun edit(change: (List<HuaweiAlarm>) -> List<HuaweiAlarm>) {
        _state.update { it.copy(alarms = change(it.alarms), unsent = true, sent = null) }
    }
}
