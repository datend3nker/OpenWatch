package tech.mmarca.openwatch.features.watches.wearos

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.healthcalculations.signal.PulseWaveConfidence
import tech.mmarca.healthcalculations.signal.PulseWaveFeatures
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.data.repository.contract.CuffReadingSource
import tech.mmarca.openwatch.data.repository.contract.PulseWaveWindowSource
import tech.mmarca.openwatch.data.repository.BleDeviceRepository
import tech.mmarca.openwatch.devices.wearos.calibration.BpCalibrationPairs
import tech.mmarca.openwatch.devices.wearos.calibration.BpEstimateStatus
import tech.mmarca.openwatch.devices.wearos.isWearOs
import tech.mmarca.openwatch.devices.wearos.calibration.ManualCuffAdd
import tech.mmarca.openwatch.devices.wearos.calibration.isCountedSystolic
import tech.mmarca.openwatch.devices.wearos.calibration.ManualCuffProblem
import tech.mmarca.openwatch.devices.wearos.calibration.ManualCuffReadings
import tech.mmarca.openwatch.navigation.DeviceDetail

/** A reading the wearer typed in, and whether the watch has a usable pulse-wave window within the gap the validation allows. */
@Immutable
data class ManualCuffEntry(
    val reading: CuffReading,
    val paired: Boolean,
    /** False when the systolic is outside the range the method works in: kept and listed, never counted. */
    val inRange: Boolean = true,
    /** The paired window's confidence in percent, and its distance from the reading in minutes, rounded; null with no window within reach. */
    val windowPercent: Int? = null,
    val gapMinutes: Long? = null,
)

/** The entry dialog: what is typed (text, as typed), when the measurement was taken, and what is wrong with it. */
@Immutable
data class ManualCuffDialogState(
    val systolic: String = "",
    val diastolic: String = "",
    val pulse: String = "",
    val atMillis: Long = 0L,
    val problem: ManualCuffProblem? = null,
    /** Another reading less than a minute from [atMillis] is kept; saving replaces it. */
    val replacesEarlier: Boolean = false,
)

@Immutable
data class ManualCuffUiState(
    val entries: List<ManualCuffEntry> = emptyList(),
    /** Null while the dialog is closed. */
    val dialog: ManualCuffDialogState? = null,
    /** The newest pulse-wave window of the last hour on the phone: its confidence in percent and whether that is good enough to use; null with none. */
    val latestWindowPercent: Int? = null,
    val latestWindowGood: Boolean = false,
    /** Counts up whenever the readings changed, so the card's counts are read again. */
    val version: Int = 0,
)

/**
 * The cuff readings the wearer typed in for one Wear OS watch ([ManualCuffReadings]): the entry dialog's state, the
 * list with delete, and the pairing with the watch's windows read again after each change. Values are never logged.
 */
@HiltViewModel
class ManualCuffViewModel(
    savedStateHandle: SavedStateHandle,
    private val readings: ManualCuffReadings,
    private val calibration: BpCalibrationPairs,
    private val windows: PulseWaveWindowSource,
    private val dispatchers: DispatcherProvider,
    private val clock: () -> Long,
    /** Every Wear OS watch: the readings are the phone's, so a pair made for one of them with a reading that is gone or replaced goes from each. */
    private val watchIds: () -> List<String>,
    private val zone: () -> ZoneId,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        readings: ManualCuffReadings,
        calibration: BpCalibrationPairs,
        windows: PulseWaveWindowSource,
        dispatchers: DispatcherProvider,
        devices: BleDeviceRepository,
    ) : this(
        savedStateHandle, readings, calibration, windows, dispatchers, System::currentTimeMillis,
        { devices.devices.filter { it.isWearOs }.map { it.id } }, ZoneId::systemDefault,
    )

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val state = MutableStateFlow(ManualCuffUiState())
    val uiState: StateFlow<ManualCuffUiState> = state.asStateFlow()

    /** Reads the readings and which of them have a window; the pairs are the card's to refresh, this only looks. */
    fun load() {
        viewModelScope.launch { publish() }
    }

    fun openDialog() {
        state.update { it.copy(dialog = ManualCuffDialogState(atMillis = clock()).withTime()) }
    }

    fun dismissDialog() {
        state.update { it.copy(dialog = null) }
    }

    fun setSystolic(text: String) = edit { it.copy(systolic = digits(text)) }

    fun setDiastolic(text: String) = edit { it.copy(diastolic = digits(text)) }

    fun setPulse(text: String) = edit { it.copy(pulse = digits(text)) }

    /** The measurement was taken at [hour]:[minute] today. */
    fun setTime(hour: Int, minute: Int) = edit {
        val day = Instant.ofEpochMilli(clock()).atZone(zone()).toLocalDate()
        it.copy(atMillis = day.atTime(hour, minute).atZone(zone()).toInstant().toEpochMilli())
    }

    /** Keeps the reading when it passes [ManualCuffReadings.check]; otherwise the dialog stays open and says why. */
    fun save() {
        val dialog = state.value.dialog ?: return
        val reading = CuffReading(
            dialog.atMillis,
            dialog.systolic.toIntOrNull() ?: 0,
            dialog.diastolic.toIntOrNull() ?: 0,
            if (dialog.pulse.isEmpty()) CuffReadingSource.NO_PULSE else dialog.pulse.toIntOrNull() ?: 0,
        )
        viewModelScope.launch {
            val result = withContext(dispatchers.io) { readings.add(reading) }
            when (result) {
                is ManualCuffAdd.Refused -> state.update { it.copy(dialog = dialog.copy(problem = result.problem)) }
                is ManualCuffAdd.Kept -> {
                    // A replaced reading's pair would still count with the values it was paired with.
                    withContext(dispatchers.io) { result.dropped.forEach { forgetEverywhere(it) } }
                    state.update { it.copy(dialog = null) }
                    changed()
                }
            }
        }
    }

    fun delete(atMillis: Long) {
        viewModelScope.launch {
            withContext(dispatchers.io) {
                readings.remove(atMillis)
                // The pair kept for it goes with it: a reading that is gone must not stay counted.
                forgetEverywhere(atMillis)
            }
            changed()
        }
    }

    private suspend fun forgetEverywhere(atMillis: Long) {
        (watchIds() + deviceId).distinct().forEach { calibration.forget(it, atMillis) }
    }

    private suspend fun changed() {
        withContext(dispatchers.io) { calibration.refresh(deviceId) }
        publish()
        state.update { it.copy(version = it.version + 1) }
    }

    private suspend fun publish() {
        val (entries, latest) = withContext(dispatchers.io) {
            val byCuff = calibration.pairs(deviceId).associateBy { it.pair.cuff.atMillis }
            val list = readings.all().map { r ->
                val pair = byCuff[r.atMillis]
                // Usable as the validation counts a pair: a window of good confidence within the gap the validation allows, with the beats and the motion it asks.
                val usable = pair != null && pair.counts && BpEstimateStatus.isUsableSample(pair)
                ManualCuffEntry(
                    reading = r,
                    paired = usable,
                    inRange = isCountedSystolic(r.systolicMmHg),
                    windowPercent = pair?.features?.quality100,
                    gapMinutes = pair?.let { (it.pair.distanceMillis + MILLIS_PER_MINUTE / 2) / MILLIS_PER_MINUTE },
                )
            }
            list to windows.since(deviceId, clock() - LATEST_LOOKBACK_MILLIS).maxByOrNull { it.epochMillis }
        }
        state.update {
            it.copy(
                entries = entries,
                latestWindowPercent = latest?.quality100,
                latestWindowGood = latest != null && latest.quality100 >= PulseWaveConfidence.percent(PulseWaveFeatures.GOOD_CONFIDENCE),
            )
        }
    }

    private fun edit(change: (ManualCuffDialogState) -> ManualCuffDialogState) {
        state.update { s -> s.copy(dialog = s.dialog?.let { change(it).copy(problem = null).withTime() }) }
    }

    private fun ManualCuffDialogState.withTime() = copy(replacesEarlier = readings.hasNear(atMillis))

    private fun digits(text: String) = text.filter(Char::isDigit).take(MAX_DIGITS)

    private companion object {
        const val MAX_DIGITS = 3
        const val MILLIS_PER_MINUTE = 60_000L
        const val LATEST_LOOKBACK_MILLIS = 60L * MILLIS_PER_MINUTE
    }
}
