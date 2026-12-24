package tech.mmarca.openwatch.features.watches.huawei

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.devices.huawei.HuaweiRouteSend
import tech.mmarca.openwatch.devices.huawei.HuaweiRouteService
import tech.mmarca.openwatch.navigation.DeviceDetail

/** Sending a route to the band: whether it takes one, one on its way, and how the last went ([unreachable] where the band was not reached). */
@Immutable
data class HuaweiRouteUiState(
    val available: Boolean = false,
    val sending: Boolean = false,
    val sent: HuaweiRouteSend? = null,
    val unreachable: Boolean = false,
)

/** A GPX file the wearer picks, sent to the band to follow in a workout. */
@HiltViewModel
class HuaweiRouteViewModel internal constructor(
    savedStateHandle: SavedStateHandle,
    private val dispatchers: DispatcherProvider,
    available: (String) -> Boolean,
    private val send: suspend (String, String, String) -> HuaweiRouteSend,
    private val readText: (Uri) -> String?,
    private val defaultName: String,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        dispatchers: DispatcherProvider,
        service: HuaweiRouteService,
        @ApplicationContext context: Context,
    ) : this(
        savedStateHandle, dispatchers, service::available, service::send, { uri -> readCapped(context, uri) },
        context.getString(R.string.huawei_route_default_name),
    )

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val _state = MutableStateFlow(HuaweiRouteUiState(available = available(deviceId)))
    val state: StateFlow<HuaweiRouteUiState> = _state.asStateFlow()

    /** Reads the file at [uri] and sends its route. */
    fun send(uri: Uri) {
        if (_state.value.sending) return
        _state.update { it.copy(sending = true, sent = null, unreachable = false) }
        viewModelScope.launch(dispatchers.io) {
            val text = readText(uri)
            if (text == null) {
                _state.update { it.copy(sending = false, sent = HuaweiRouteSend.NOT_A_ROUTE) }
                return@launch
            }
            runSuspendCatching { send(deviceId, text, defaultName) }
                .onSuccess { sent -> _state.update { it.copy(sending = false, sent = sent) } }
                .onFailure { _state.update { it.copy(sending = false, unreachable = true) } }
        }
    }

    private companion object {
        /** A GPX file larger than this is no route a band could hold. */
        const val MAX_BYTES = 16 * 1024 * 1024

        fun readCapped(context: Context, uri: Uri): String? = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(BUFFER)
                while (out.size() <= MAX_BYTES) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                out.takeIf { it.size() <= MAX_BYTES }?.toString(Charsets.UTF_8.name())
            }
        }.getOrNull()

        const val BUFFER = 64 * 1024
    }
}
