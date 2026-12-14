package tech.mmarca.openwatch.features.monitors.omron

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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.omron.OmronEarlierReadings
import tech.mmarca.openwatch.devices.omron.OmronReading
import tech.mmarca.openwatch.devices.omron.OmronReadingWatch
import tech.mmarca.openwatch.devices.omron.OmronStore
import tech.mmarca.openwatch.devices.omron.isEarlierWithTime
import tech.mmarca.openwatch.navigation.DeviceDetail

/** One reading of the monitor's memory, as the panel lists it. */
@Immutable
data class OmronReadingRow(
    val systolicMmHg: Int,
    val diastolicMmHg: Int,
    val pulseBpm: Int,
    /** When it was taken; null where the monitor's clock could not say. */
    val at: Instant?,
    val state: OmronReading.State,
    val irregularPulse: Boolean,
    val bodyMovement: Boolean,
    val cuffLoose: Boolean,
    /** From before the monitor was added, with a time: Health Connect can have it when asked. */
    val canBeImported: Boolean = false,
)

/** The import of the readings from before the monitor was added: whether it runs, and how the last one ended. */
@Immutable
data class OmronImportState(
    val running: Boolean = false,
    val result: DeviceSyncResult? = null,
)

/**
 * The Omron panel's state: the monitor's memory as the last sync read it, the newest reading
 * first, each with what the monitor flagged on it and what became of it, whether a reading
 * the monitor takes starts its sync, and the import of what the monitor held before it was
 * added. Health Connect has the pressures and the pulse; the flags are only here.
 */
@HiltViewModel
class OmronMonitorPanelViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val store: OmronStore,
    private val watch: OmronReadingWatch,
    private val earlier: OmronEarlierReadings,
    private val registry: DeviceRegistry,
    private val dispatchers: DispatcherProvider,
) : ViewModel() {

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val _automatic = MutableStateFlow(watch.isAutomatic(deviceId))
    val automatic: StateFlow<Boolean> = _automatic.asStateFlow()

    /** The monitor's switch. The scan it starts or stops is the system's, so off the main thread. */
    fun setAutomatic(automatic: Boolean) {
        _automatic.value = automatic
        viewModelScope.launch(dispatchers.io) { watch.setAutomatic(deviceId, automatic) }
    }

    private val _readings = MutableStateFlow(read())
    val readings: StateFlow<List<OmronReadingRow>> = _readings.asStateFlow()

    private val _import = MutableStateFlow(OmronImportState())
    val import: StateFlow<OmronImportState> = _import.asStateFlow()

    /** Hands the readings from before the monitor was added on to Health Connect: those it put a time on. */
    fun importEarlier() {
        val device = registry.devices.firstOrNull { it.id == deviceId } ?: return
        if (_import.value.running) return
        _import.value = OmronImportState(running = true)
        viewModelScope.launch {
            val result = withContext(dispatchers.io) { earlier.import(device) }
            refresh()
            _import.value = OmronImportState(result = result)
        }
    }

    /** Reads what is kept again: a sync started or ended, here or while the screen was away. */
    fun refresh() {
        _readings.value = read()
    }

    private fun read(): List<OmronReadingRow> = store.readings(deviceId).mapNotNull { reading ->
        val record = reading.record ?: return@mapNotNull null
        OmronReadingRow(
            systolicMmHg = record.systolicMmHg,
            diastolicMmHg = record.diastolicMmHg,
            pulseBpm = record.pulseBpm,
            // Only where the monitor's stamp is a time: a reading kept before that was told apart has one that is not.
            at = reading.atMillis?.takeIf { record.time != null }?.let(Instant::ofEpochMilli),
            state = reading.state,
            irregularPulse = record.irregularPulse,
            bodyMovement = record.bodyMovement,
            cuffLoose = record.cuffLoose,
            canBeImported = reading.isEarlierWithTime,
        )
    }
}
