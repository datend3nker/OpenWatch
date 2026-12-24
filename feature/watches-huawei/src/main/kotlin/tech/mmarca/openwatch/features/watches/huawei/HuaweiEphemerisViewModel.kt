package tech.mmarca.openwatch.features.watches.huawei

import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.devices.huawei.HuaweiBridgeAgnss
import tech.mmarca.openwatch.devices.huawei.HuaweiBridgePredicted
import tech.mmarca.openwatch.devices.huawei.HuaweiBridgeSatellites
import tech.mmarca.openwatch.devices.huawei.HuaweiEphemerisHeld
import tech.mmarca.openwatch.devices.huawei.HuaweiEphemerisImport
import tech.mmarca.openwatch.devices.huawei.HuaweiEphemerisStore
import tech.mmarca.openwatch.devices.huawei.HuaweiLog
import tech.mmarca.openwatch.devices.huawei.HuaweiStore
import tech.mmarca.openwatch.devices.huawei.isSatelliteLogLine
import tech.mmarca.openwatch.navigation.DeviceDetail

/**
 * The watch's satellite data: whether it ever asked (the section shows only then), when it last did
 * and what for, the wearer's switch, the package kept, and how the last import went.
 */
@Immutable
data class HuaweiEphemerisUiState(
    val askedAt: Instant? = null,
    val wanted: String? = null,
    val on: Boolean = false,
    val held: HuaweiEphemerisHeld? = null,
    val imported: HuaweiEphemerisImport? = null,
    /** Whether OpenBridge is installed, and what it last gave and when. */
    val bridgeInstalled: Boolean = false,
    val bridge: HuaweiBridgeAgnss? = null,
    val bridgeAt: Instant? = null,
    /** What OpenBridge last gave for the predicted orbits, and when. */
    val predicted: HuaweiBridgePredicted? = null,
    val predictedAt: Instant? = null,
)

/** The panel's satellite data section: the switch, the package's import, what the watch asks for. */
@HiltViewModel
class HuaweiEphemerisViewModel internal constructor(
    savedStateHandle: SavedStateHandle,
    private val dispatchers: DispatcherProvider,
    private val store: HuaweiStore,
    private val packages: HuaweiEphemerisPackages,
    private val logLines: () -> List<String> = { HuaweiLog.lines() },
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        dispatchers: DispatcherProvider,
        store: HuaweiStore,
        packages: HuaweiEphemerisStore,
        bridge: HuaweiBridgeSatellites,
    ) : this(savedStateHandle, dispatchers, store, HuaweiEphemerisPackages(packages::import, { packages.held.value }, { packages.bridge.value }, bridge::installed, { packages.predicted.value }))

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val _state = MutableStateFlow(read())
    val state: StateFlow<HuaweiEphemerisUiState> = _state.asStateFlow()

    private val _details = MutableStateFlow<List<String>?>(null)

    /** The satellite data's lines of the family's log as they stood when the wearer asked; null while not shown. */
    val details: StateFlow<List<String>?> = _details.asStateFlow()

    /** Shows each step of the watch's satellite data updates: what a wearer whose watch says it timed out shares. */
    fun showDetails() {
        _details.value = logLines().filter(::isSatelliteLogLine)
    }

    fun dismissDetails() {
        _details.value = null
    }

    /** Reads again what the watch last asked for, as it asks while the panel is open. */
    fun refresh() {
        _state.update { read().copy(imported = it.imported) }
    }

    fun setOn(on: Boolean) {
        _state.update { it.copy(on = on) }
        viewModelScope.launch(dispatchers.io) { store.putSendsEphemeris(deviceId, on) }
    }

    fun import(uri: Uri) {
        viewModelScope.launch(dispatchers.io) {
            val imported = packages.import(uri)
            _state.update { read().copy(imported = imported) }
        }
    }

    private fun read(): HuaweiEphemerisUiState {
        val asked = store.ephemerisAsked(deviceId)
        return HuaweiEphemerisUiState(
            askedAt = asked?.first?.let(Instant::ofEpochMilli),
            wanted = asked?.second,
            on = store.sendsEphemeris(deviceId),
            held = packages.held(),
            bridgeInstalled = packages.installed(),
            bridge = packages.bridge()?.first,
            bridgeAt = packages.bridge()?.second?.let(Instant::ofEpochMilli),
            predicted = packages.predicted()?.first,
            predictedAt = packages.predicted()?.second?.let(Instant::ofEpochMilli),
        )
    }
}

/** What the section needs of the package store: its import, and what it holds. */
class HuaweiEphemerisPackages(
    val import: (Uri) -> HuaweiEphemerisImport = { HuaweiEphemerisImport.UNREADABLE },
    val held: () -> HuaweiEphemerisHeld? = { null },
    val bridge: () -> Pair<HuaweiBridgeAgnss, Long>? = { null },
    val installed: () -> Boolean = { false },
    val predicted: () -> Pair<HuaweiBridgePredicted, Long>? = { null },
)
