package tech.mmarca.openwatch.features.watches.generic

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.runningFold
import tech.mmarca.openwatch.core.presentation.DisplayValue
import tech.mmarca.openwatch.core.presentation.UnitFormatter
import tech.mmarca.openwatch.domain.model.BleSensorCapability
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.ui.R as UiR
import tech.mmarca.openwatch.features.device.R
import tech.mmarca.openwatch.data.repository.BleDeviceRepository
import tech.mmarca.openwatch.devices.core.DeviceFamilies
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.LiveReadingKind
import tech.mmarca.openwatch.devices.core.measure.MeasurementOutcome
import tech.mmarca.openwatch.devices.core.measure.MeasurementSink
import tech.mmarca.openwatch.features.watches.WatchDevicePanel
import tech.mmarca.openwatch.features.watches.toScreenError
import tech.mmarca.openwatch.core.presentation.resolve
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.ui.components.InlineGrantPrompt
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.SectionHeader
import tech.mmarca.openwatch.ui.components.rememberHealthConnectPermissionLauncher
import tech.mmarca.openwatch.ui.theme.OpenWatchTheme
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * The panel of a device whose family brings none of its own: what every family can say through
 * its contracts. Its live readings while the screen is open, when the family streams some (a
 * heart rate, a bike's or a run's figures), the wheel's circumference of a speed sensor, and what
 * it pushed that Health Connect has not taken yet, with the grant that would let it
 * ([MeasurementSink.backlog]).
 */
@HiltViewModel
class GenericDevicePanelViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val deviceRepository: BleDeviceRepository,
    private val families: DeviceFamilies,
    private val sink: MeasurementSink,
    private val units: UnitFormatter,
) : ViewModel() {

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val device: Flow<BleSensorDevice?> = deviceRepository.devicesFlow
        .map { devices -> devices.firstOrNull { it.id == deviceId } }

    /**
     * The newest reading of each kind the device streams, none while none arrives. Streams only
     * while the screen collects it, so the family holds its link only while someone looks.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val latest: StateFlow<Map<LiveReadingKind, Double>> = device
        .distinctUntilChanged { old, new -> old?.address == new?.address && old?.enabled == new?.enabled }
        .flatMapLatest { device -> device?.takeIf { it.enabled }?.let(::readings) ?: emptyFlow() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LIVE_STOP_TIMEOUT_MS), emptyMap())

    /** The device's heart rate as it is measured, null while none arrives. */
    val liveHeartRateBpm: StateFlow<Int?> = latest
        .map { it[LiveReadingKind.HEART_RATE]?.roundToInt() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LIVE_STOP_TIMEOUT_MS), null)

    /** A bike's sensor's or a foot pod's figures as they are measured, a line each for what it measures. */
    val sensorLines: StateFlow<List<SensorLine>> = combine(device, latest) { device, latest ->
        device?.let { sensorLines(families.of(it)?.features(it).orEmpty(), latest) }.orEmpty()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(LIVE_STOP_TIMEOUT_MS), emptyList())

    /** The wheel's circumference in millimetres, for a device that measures a wheel's speed; null for any other. */
    val wheelCircumferenceMm: StateFlow<Int?> = device
        .map { device ->
            device?.takeIf { BleSensorCapability.CYCLING_SPEED_DISTANCE in it.capabilities }
                ?.let { it.wheelCircumferenceMm ?: BleSensorDevice.DefaultWheelCircumferenceMm }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LIVE_STOP_TIMEOUT_MS), null)

    /** Keeps [millimetres] as the wheel's circumference; false, and nothing kept, outside what a wheel measures. */
    fun setWheelCircumference(millimetres: Int): Boolean {
        if (millimetres !in BleSensorDevice.MinWheelCircumferenceMm..BleSensorDevice.MaxWheelCircumferenceMm) return false
        deviceRepository.updateDevice(deviceId, wheelCircumferenceMm = millimetres)
        return true
    }

    /** What the device pushed that is still waiting for Health Connect; null when nothing is. */
    val backlog: StateFlow<MeasurementOutcome?> = sink.backlog
        .map { it[deviceId] }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LIVE_STOP_TIMEOUT_MS), sink.backlog.value[deviceId])

    private val _missingLiveGrants = MutableStateFlow<Set<String>>(emptySet())

    /**
     * The Health Connect grants the device's live readings need that the app lacks, for a family
     * that reads them from Health Connect (earbuds through LibrePods); the panel asks for them.
     */
    val missingLiveGrants: StateFlow<Set<String>> = _missingLiveGrants.asStateFlow()

    init {
        refreshLiveGrants()
    }

    /** Asks the family again: on opening, and after a grant. */
    fun refreshLiveGrants() {
        val device = deviceRepository.devices.firstOrNull { it.id == deviceId } ?: return
        val family = families.of(device) ?: return
        viewModelScope.launch {
            _missingLiveGrants.value = try {
                family.missingLiveGrants(device)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Health Connect did not answer: nothing is asked for rather than a grant the app may hold.
                emptySet()
            }
        }
    }

    /** Tries the waiting measurements again: after a grant, or on a tap. */
    fun retry() {
        val device = deviceRepository.devices.firstOrNull { it.id == deviceId } ?: return
        viewModelScope.launch { sink.retryPending(device) }
    }

    private fun readings(device: BleSensorDevice): Flow<Map<LiveReadingKind, Double>> {
        val family = families.of(device)?.takeIf { it.features(device).any(LIVE_FEATURES::contains) } ?: return emptyFlow()
        return family.liveReadings(device)
            // A wheel's distance is a step since the last, no figure to show.
            .filter { it.kind != LiveReadingKind.CYCLING_DISTANCE }
            .runningFold(emptyMap<LiveReadingKind, Double>()) { latest, reading -> latest + (reading.kind to reading.value) }
            // A stream that fails shows no reading; the family retries on its own while collected.
            .catch { error -> if (error is CancellationException) throw error }
    }

    /** A line for each figure beyond the heart rate that [features] stream, with the newest value in [latest]. */
    private fun sensorLines(features: Set<DeviceFeature>, latest: Map<LiveReadingKind, Double>): List<SensorLine> = buildList {
        fun perMinute(value: Double, unit: String) = DisplayValue(units.count(value.roundToInt()), unit).text
        if (DeviceFeature.LIVE_POWER in features) {
            add(SensorLine(R.string.settings_sensors_capability_cycling_power, latest[LiveReadingKind.POWER]?.let { units.power(it).text }))
        }
        if (DeviceFeature.LIVE_CYCLING_CADENCE in features) {
            add(SensorLine(R.string.settings_sensors_capability_cycling_cadence, latest[LiveReadingKind.CYCLING_CADENCE]?.let { perMinute(it, "rpm") }))
        }
        if (DeviceFeature.LIVE_CYCLING_SPEED in features) {
            add(SensorLine(R.string.settings_sensors_capability_cycling_speed, latest[LiveReadingKind.CYCLING_SPEED]?.let { units.speed(it).text }))
        }
        if (DeviceFeature.LIVE_RUNNING_SPEED in features) {
            val run = listOfNotNull(
                latest[LiveReadingKind.RUNNING_SPEED]?.let { units.speed(it).text },
                latest[LiveReadingKind.CADENCE]?.let { perMinute(it, "spm") },
            )
            add(SensorLine(R.string.settings_sensors_capability_running_speed_cadence, run.joinToString(" · ").ifEmpty { null }))
        }
    }
}

/** One figure a sensor streams: what it is, and its value now, null while none came. */
@Immutable
data class SensorLine(@param:StringRes val label: Int, val value: String?)

/** What a device streams that the panel shows. */
private val LIVE_FEATURES = setOf(
    DeviceFeature.LIVE_HEART_RATE,
    DeviceFeature.LIVE_POWER,
    DeviceFeature.LIVE_CYCLING_CADENCE,
    DeviceFeature.LIVE_CYCLING_SPEED,
    DeviceFeature.LIVE_RUNNING_SPEED,
)

/**
 * The generic half of the device destination, for a family with no panel of its own: the only
 * place that knows [GenericDevicePanelViewModel]. It owns the Health Connect request for the
 * grants the waiting measurements need, and draws [content] with the panel.
 */
@Composable
fun GenericDevicePanelRoute(
    features: Set<DeviceFeature>,
    viewModel: GenericDevicePanelViewModel = hiltViewModel(),
    content: @Composable (WatchDevicePanel) -> Unit,
) {
    val streams = DeviceFeature.LIVE_HEART_RATE in features
    val backlog by viewModel.backlog.collectAsStateWithLifecycle()
    val grantLauncher = rememberHealthConnectPermissionLauncher(onGranted = viewModel::retry)
    val liveGrantLauncher = rememberHealthConnectPermissionLauncher(onResult = viewModel::refreshLiveGrants)
    content(
        WatchDevicePanel(
            afterHeader = {
                val lines by viewModel.sensorLines.collectAsStateWithLifecycle()
                val wheel by viewModel.wheelCircumferenceMm.collectAsStateWithLifecycle()
                if (streams || lines.isNotEmpty()) SectionHeader(stringResource(R.string.device_live_section))
                if (streams) {
                    val bpm by viewModel.liveHeartRateBpm.collectAsStateWithLifecycle()
                    val missing by viewModel.missingLiveGrants.collectAsStateWithLifecycle()
                    LiveHeartRateCard(bpm)
                    if (missing.isNotEmpty()) LiveGrantCard(onGrant = { liveGrantLauncher.launch(missing) })
                }
                if (lines.isNotEmpty()) SensorLinesCard(lines)
                wheel?.let { WheelCircumferenceCard(it, onChange = viewModel::setWheelCircumference) }
                backlog?.let { waiting -> BacklogCard(waiting, onGrant = { grantLauncher.launch(waiting.withheld) }) }
            },
        ),
    )
}

/** The heart rate the device streams while the screen is open. */
@Composable
internal fun LiveHeartRateCard(bpm: Int?) {
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg)) {
            Text(text = stringResource(R.string.settings_sensors_capability_heart_rate), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = bpm?.let { stringResource(R.string.settings_watch_live_now, it) } ?: stringResource(R.string.device_live_waiting),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            )
        }
    }
}

/** A bike's sensor's or a foot pod's figures while the screen is open. */
@Composable
internal fun SensorLinesCard(lines: List<SensorLine>) {
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            lines.forEach { line ->
                Column {
                    Text(text = stringResource(line.label), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = line.value ?: stringResource(R.string.device_live_waiting),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    }
}

/**
 * The wheel's circumference a speed sensor's turns are counted in, kept as soon as it is a whole
 * number a wheel can measure.
 */
@Composable
internal fun WheelCircumferenceCard(millimetres: Int, onChange: (Int) -> Boolean) {
    var text by rememberSaveable { mutableStateOf(millimetres.toString()) }
    var invalid by rememberSaveable { mutableStateOf(false) }
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg)) {
            OutlinedTextField(
                value = text,
                onValueChange = { typed ->
                    text = typed.filter(Char::isDigit).take(MAX_WHEEL_DIGITS)
                    invalid = text.toIntOrNull()?.let(onChange) != true
                },
                label = { Text(stringResource(R.string.settings_sensors_wheel_circumference)) },
                supportingText = {
                    if (invalid) {
                        Text(
                            stringResource(
                                R.string.settings_sensors_wheel_circumference_hint,
                                BleSensorDevice.MinWheelCircumferenceMm,
                                BleSensorDevice.MaxWheelCircumferenceMm,
                            ),
                        )
                    }
                },
                isError = invalid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The live heart rate comes from Health Connect, and a read it needs is not granted. */
@Composable
internal fun LiveGrantCard(onGrant: () -> Unit) {
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg)) {
            InlineGrantPrompt(
                message = stringResource(R.string.device_live_grant),
                actionLabel = stringResource(UiR.string.action_grant_permission),
                onGrant = onGrant,
            )
        }
    }
}

/** Readings the device handed over that Health Connect has not taken yet, and why. */
@Composable
internal fun BacklogCard(backlog: MeasurementOutcome, onGrant: () -> Unit) {
    if (backlog.pending == 0) return
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(Spacing.lg)) {
            val waiting = pluralStringResource(R.plurals.device_readings_waiting, backlog.pending, backlog.pending)
            if (backlog.withheld.isNotEmpty()) {
                InlineGrantPrompt(
                    message = stringResource(R.string.device_readings_waiting_grant, waiting),
                    actionLabel = stringResource(UiR.string.action_grant_permission),
                    onGrant = onGrant,
                )
            } else {
                Text(text = waiting, style = MaterialTheme.typography.bodyMedium)
                backlog.failure?.toScreenError().resolve()?.let { reason ->
                    Text(
                        text = reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GenericDevicePanelPreview() {
    OpenWatchTheme {
        Column {
            LiveHeartRateCard(bpm = 128)
            SensorLinesCard(listOf(SensorLine(R.string.settings_sensors_capability_cycling_power, "245 W"), SensorLine(R.string.settings_sensors_capability_cycling_speed, null)))
            WheelCircumferenceCard(2_100, onChange = { true })
            LiveGrantCard(onGrant = {})
            BacklogCard(MeasurementOutcome(pending = 3, withheld = setOf("android.permission.health.WRITE_HEART_RATE")), onGrant = {})
        }
    }
}

/** Keeps the live stream through a rotation; longer, and the device's link stays up for nothing. */
private const val LIVE_STOP_TIMEOUT_MS = 5_000L

/** A wheel's circumference is four digits at most (3000 mm). */
private const val MAX_WHEEL_DIGITS = 4
