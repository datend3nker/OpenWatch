package tech.mmarca.openwatch.features.watches.huawei

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.presentation.AppVersionName
import tech.mmarca.openwatch.devices.huawei.HuaweiAlarms
import tech.mmarca.openwatch.devices.huawei.HuaweiBandFinder
import tech.mmarca.openwatch.devices.huawei.HuaweiCalendarRelay
import tech.mmarca.openwatch.devices.huawei.HuaweiCameraRemote
import tech.mmarca.openwatch.devices.huawei.HuaweiGps
import tech.mmarca.openwatch.devices.huawei.HuaweiGpsRelay
import tech.mmarca.openwatch.devices.huawei.HuaweiHeldLinks
import tech.mmarca.openwatch.devices.huawei.HuaweiCalendarSync
import tech.mmarca.openwatch.devices.huawei.HuaweiLinkedWorkout
import tech.mmarca.openwatch.devices.huawei.HuaweiFindBand
import tech.mmarca.openwatch.devices.huawei.HuaweiLog
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardFailure
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardOutcome
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardStep
import tech.mmarca.openwatch.devices.huawei.HuaweiStore
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFaces
import tech.mmarca.openwatch.devices.huawei.OnboardHuaweiWatchUseCase
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.features.watches.syncDetailsReport
import tech.mmarca.openwatch.navigation.DeviceDetail

/** What the panel says of the band: what it is, as it said at its last session. */
@Immutable
data class HuaweiBandRow(
    val model: String?,
    val software: String?,
    val charging: Boolean?,
    /** The band refused the kept key at its last session: it must be added again. */
    val refused: Boolean,
    /** Whether the phone's notifications go to the band. */
    val notifications: Boolean = true,
    /** Whether the band said it can be found from the phone. */
    val canFind: Boolean = false,
    /** Whether the band said it takes alarms. */
    val hasAlarms: Boolean = false,
    /** Whether the band said it has watch faces to manage. */
    val hasFaces: Boolean = false,
    /** Whether the band has a calendar app the phone fills. */
    val hasCalendar: Boolean = false,
    /** Whether the phone's calendar goes to the band. */
    val calendar: Boolean = false,
    /** Whether the band's camera app works the phone's camera. */
    val hasCamera: Boolean = false,
    /** Whether the band's workouts can take the phone's GPS. */
    val hasGps: Boolean = false,
    /** Whether they do. */
    val phoneGps: Boolean = false,
    /** Whether the band is told the phone is a Huawei phone: an experiment for older bands' Outdoor cycle. */
    val asHuaweiPhone: Boolean = false,
    /** Whether the band can show another app's workout as it records, and whether it does. */
    val hasPhoneWorkout: Boolean = false,
    val phoneWorkout: Boolean = false,
)

/** Pairing the band again in place: the step that runs, or why the last try did not finish, with its lines to send. */
@Immutable
data class HuaweiPairAgainState(
    val running: Boolean = false,
    val step: HuaweiOnboardStep? = null,
    @param:StringRes val failure: Int? = null,
    val details: String? = null,
)

/** Finding the band: whether it is alerting, and whether the last try could not reach it. */
@Immutable
data class HuaweiFindState(val alerting: Boolean = false, val failed: Boolean = false)

/** The Huawei panel's state, read from what the family keeps for the band. */
@HiltViewModel
class HuaweiWatchPanelViewModel internal constructor(
    savedStateHandle: SavedStateHandle,
    private val store: HuaweiStore,
    private val dispatchers: DispatcherProvider,
    private val findBand: suspend (BleSensorDevice, Deferred<Unit>) -> Boolean,
    private val calendarSwitchedOn: () -> Unit = {},
    /** The app's version, which the sync details' first line names. */
    val appVersion: String = "",
    private val logLines: () -> List<String> = { HuaweiLog.lines() },
    private val pairBandAgain: suspend (BleSensorDevice, (HuaweiOnboardStep) -> Unit) -> HuaweiOnboardOutcome =
        { _, _ -> HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.UNREACHABLE) },
    /** Where the log stands, and its lines since: what a pairing that fails hands over. */
    private val logMark: () -> Long = { HuaweiLog.mark() },
    private val logSince: (Long) -> List<String> = { HuaweiLog.lines(since = it) },
    /** Tells the band held now whether the phone lends it its GPS. */
    private val phoneGpsSwitched: (String) -> Unit = {},
    /** Lets the band held now go, so the next link answers its phone-info question anew. */
    private val asHuaweiPhoneSwitched: (String) -> Unit = {},
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        store: HuaweiStore,
        dispatchers: DispatcherProvider,
        finder: HuaweiBandFinder,
        calendar: HuaweiCalendarRelay,
        @AppVersionName versionName: String,
        onboard: OnboardHuaweiWatchUseCase,
        gps: HuaweiGpsRelay,
        held: HuaweiHeldLinks,
    ) : this(
        savedStateHandle, store, dispatchers, finder::find, calendar::syncNow, versionName, pairBandAgain = onboard::again,
        phoneGpsSwitched = gps::switched,
        asHuaweiPhoneSwitched = { id -> held.linkFor(id)?.let { held.retire(id, it) } },
    )

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val _band = MutableStateFlow(read())
    val band: StateFlow<HuaweiBandRow> = _band.asStateFlow()

    private val _find = MutableStateFlow(HuaweiFindState())
    val find: StateFlow<HuaweiFindState> = _find.asStateFlow()

    private var stopFind: CompletableDeferred<Unit>? = null

    private val _syncDetails = MutableStateFlow<List<String>?>(null)

    /** The family's log as it stood when the wearer asked for it; null while it is not shown. */
    val syncDetails: StateFlow<List<String>?> = _syncDetails.asStateFlow()

    /** Shows what the bands' links and syncs did, as [HuaweiLog] holds it now. */
    fun showSyncDetails() {
        _syncDetails.value = logLines()
    }

    fun dismissSyncDetails() {
        _syncDetails.value = null
    }

    private val _pairAgain = MutableStateFlow(HuaweiPairAgainState())
    val pairAgain: StateFlow<HuaweiPairAgainState> = _pairAgain.asStateFlow()

    /**
     * Pairs the band again in place, for one that no longer takes its key: what is kept for it
     * stays. [onPaired] runs once it took the new key, on the main thread; a failure says why
     * and keeps the attempt's lines to show.
     */
    fun pairAgain(device: BleSensorDevice, onPaired: () -> Unit) {
        if (_pairAgain.value.running) return
        _pairAgain.value = HuaweiPairAgainState(running = true)
        viewModelScope.launch {
            val mark = logMark()
            val outcome = withContext(dispatchers.io) {
                pairBandAgain(device) { step -> _pairAgain.update { if (it.running) it.copy(step = step) else it } }
            }
            when (outcome) {
                is HuaweiOnboardOutcome.Succeeded -> {
                    _pairAgain.value = HuaweiPairAgainState()
                    _band.value = read()
                    onPaired()
                }

                is HuaweiOnboardOutcome.Failed -> _pairAgain.value = HuaweiPairAgainState(
                    failure = outcome.reason.messageRes(),
                    details = syncDetailsReport("Huawei pairing details", appVersion, logSince(mark)),
                )
            }
        }
    }

    /** The band's calendar switch; on, the calendar goes at once over the held link. The screen asks for the permission first. */
    fun setCalendar(on: Boolean) {
        _band.value = _band.value.copy(calendar = on)
        viewModelScope.launch(dispatchers.io) {
            store.putCalendar(deviceId, on)
            if (on) calendarSwitchedOn()
        }
    }

    /** The phone's GPS for the band's workouts; the band is told at once, so it offers its outdoor ride or not. The screen asks for the location permission first. */
    fun setPhoneGps(on: Boolean) {
        _band.value = _band.value.copy(phoneGps = on)
        viewModelScope.launch(dispatchers.io) {
            store.putPhoneGps(deviceId, on)
            phoneGpsSwitched(deviceId)
        }
    }

    /** The experiment that tells the band the phone is a Huawei phone; the band held now is let go, so the next link tells it. */
    fun setAsHuaweiPhone(on: Boolean) {
        _band.value = _band.value.copy(asHuaweiPhone = on)
        viewModelScope.launch(dispatchers.io) {
            store.putAsHuaweiPhone(deviceId, on)
            HuaweiLog.log("phone info: as a Huawei phone switched ${if (on) "on" else "off"}")
            asHuaweiPhoneSwitched(deviceId)
        }
    }

    /** Whether another app's workout (OpenVitals' run, walk or ride) shows on the band; it takes effect at the next recording. */
    fun setPhoneWorkout(on: Boolean) {
        _band.value = _band.value.copy(phoneWorkout = on)
        viewModelScope.launch(dispatchers.io) {
            store.putShowsPhoneWorkout(deviceId, on)
            HuaweiLog.log("linked workout: switched ${if (on) "on" else "off"}")
        }
    }

    /** Has the band alert, or stops it: one control for both, as the band alerts for a minute unless stopped. */
    fun toggleFind(device: BleSensorDevice) {
        if (_find.value.alerting) {
            stopFind?.complete(Unit)
            return
        }
        val stop = CompletableDeferred<Unit>()
        stopFind = stop
        _find.value = HuaweiFindState(alerting = true)
        viewModelScope.launch(dispatchers.io) {
            val reached = findBand(device, stop)
            _find.value = HuaweiFindState(alerting = false, failed = !reached)
        }
    }

    /** Reads what is kept again: a sync started or ended. */
    fun refresh() {
        _band.value = read()
    }

    /** The band's switch for the phone's notifications. Kept with the band; off the main thread. */
    fun setNotifications(on: Boolean) {
        _band.value = _band.value.copy(notifications = on)
        viewModelScope.launch(dispatchers.io) { store.putShowsNotifications(deviceId, on) }
    }

    private fun read(): HuaweiBandRow {
        val info = store.bandInfo(deviceId)
        return HuaweiBandRow(
            model = info?.name ?: info?.model,
            software = info?.softwareVersion,
            charging = store.charging(deviceId),
            refused = store.isRefused(deviceId),
            notifications = store.showsNotifications(deviceId),
            canFind = HuaweiFindBand.available(store.capabilities(deviceId)),
            hasAlarms = store.capabilities(deviceId).supports(HuaweiAlarms.SERVICE, HuaweiAlarms.EVENT_ALARMS),
            hasFaces = store.capabilities(deviceId).supports(HuaweiWatchFaces.SERVICE, HuaweiWatchFaces.PARAMS),
            hasCalendar = HuaweiCalendarSync.availableOn(store.capabilities(deviceId)),
            calendar = store.calendar(deviceId),
            hasCamera = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && HuaweiCameraRemote.available(store.capabilities(deviceId)),
            hasGps = HuaweiGps.available(store.capabilities(deviceId)),
            phoneGps = store.phoneGps(deviceId),
            asHuaweiPhone = store.asHuaweiPhone(deviceId),
            hasPhoneWorkout = HuaweiLinkedWorkout.available(store.capabilities(deviceId)),
            phoneWorkout = store.showsPhoneWorkout(deviceId),
        )
    }
}
