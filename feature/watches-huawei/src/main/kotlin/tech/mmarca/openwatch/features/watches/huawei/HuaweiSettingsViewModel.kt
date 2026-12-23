package tech.mmarca.openwatch.features.watches.huawei

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.devices.huawei.HuaweiChoices
import tech.mmarca.openwatch.devices.huawei.HuaweiQuickRepliesRelay
import tech.mmarca.openwatch.devices.huawei.HuaweiSettingsService
import tech.mmarca.openwatch.devices.huawei.HuaweiStore
import tech.mmarca.openwatch.devices.huawei.HuaweiStressCalibrator
import tech.mmarca.openwatch.devices.huawei.HuaweiStressOutcome
import tech.mmarca.openwatch.devices.huawei.HuaweiStressSwitch
import tech.mmarca.openwatch.devices.huawei.HuaweiWatches
import tech.mmarca.openwatch.navigation.HuaweiSettings

/** The stress calibration's sheet, step by step. */
@Immutable
sealed interface HuaweiStressCalibrationUi {
    /** What to do before starting. */
    data object Intro : HuaweiStressCalibrationUi

    data class Measuring(val secondsLeft: Int) : HuaweiStressCalibrationUi

    /** The first score and its level (1 relaxed to 4 high); [kept] when the band gets it at its next link. */
    data class Done(val score: Int, val level: Int, val kept: Boolean) : HuaweiStressCalibrationUi

    /** [unsteady]: the band's beats were not good enough; otherwise it could not be reached. */
    data class Failed(val unsteady: Boolean) : HuaweiStressCalibrationUi
}

/** Where the last change went: to the band at once, or kept for its next link. */
enum class HuaweiSettingsSaved { SENT, KEPT }

@Immutable
data class HuaweiSettingsUiState(
    val choices: HuaweiChoices = HuaweiChoices(),
    /** The commands of the settings the band takes; one it does not take is not shown. */
    val takes: Set<Int> = emptySet(),
    /** The settings the band does not list that may be offered anyway, and those that are ([HuaweiForcing]). */
    val forcible: Set<Int> = emptySet(),
    val forced: Set<Int> = emptySet(),
    val saved: HuaweiSettingsSaved? = null,
    /** Whether the band measures stress on its own once calibrated: its switch is shown. */
    val takesStress: Boolean = false,
    /** Whether a calibration is kept: stress is switched on without a new one. */
    val stressCalibrated: Boolean = false,
    /** The calibration's sheet, while it is open. */
    val calibration: HuaweiStressCalibrationUi? = null,
    /** The Huawei ID kept for the band; empty for none. */
    val account: String = "",
    /** The Huawei ID as it stands in its field. */
    val accountInput: String = "",
    /** Where the last change of the Huawei ID went. */
    val accountSaved: HuaweiSettingsSaved? = null,
    /** A changed Huawei ID waits for the wearer's word: the band asks to erase its data once told it. */
    val confirmingAccount: Boolean = false,
    /** Whether the band takes the replies it offers for a message from the phone. */
    val takesQuickReplies: Boolean = false,
    /** Those replies as kept, one a line, and as they stand in their field. */
    val quickReplies: String = "",
    val quickRepliesInput: String = "",
    val quickRepliesSaved: HuaweiSettingsSaved? = null,
) {
    val accountChanged: Boolean get() = accountInput != account
    val quickRepliesChanged: Boolean get() = quickRepliesInput != quickReplies
}

/** A band's own settings: each change kept at once and sent over the held link, or at the band's next link. Its Huawei ID is kept when saved. */
@HiltViewModel
class HuaweiSettingsViewModel internal constructor(
    savedStateHandle: SavedStateHandle,
    private val dispatchers: DispatcherProvider,
    read: (String) -> HuaweiChoices,
    takes: (String) -> Set<Int>,
    private val save: suspend (String, HuaweiChoices) -> Boolean,
    readAccount: (String) -> String? = { null },
    private val saveAccount: suspend (String, String?) -> Boolean = { _, _ -> false },
    stress: HuaweiStressSetting = HuaweiStressSetting(),
    private val forcing: HuaweiForcing = HuaweiForcing(),
    private val quickReplies: HuaweiQuickReplySetting = HuaweiQuickReplySetting(),
) : ViewModel() {
    private val switchOn = stress.switchOn
    private val takesOf = takes

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        dispatchers: DispatcherProvider,
        store: HuaweiStore,
        service: HuaweiSettingsService,
        calibrator: HuaweiStressCalibrator,
        replies: HuaweiQuickRepliesRelay,
    ) : this(
        savedStateHandle, dispatchers, store::choices, service::takes, service::save, service::account, service::saveAccount,
        HuaweiStressSetting(service::takesStress, service::stressCalibrated, calibrator::calibrate, service::switchStressOn),
        HuaweiForcing(service::forcible, service::forced, service::setForced),
        HuaweiQuickReplySetting(replies::available, replies::text, replies::save),
    )

    private val deviceId: String = savedStateHandle.toRoute<HuaweiSettings>().deviceId
    private val calibrate = stress.calibrate

    private val _state = MutableStateFlow(
        readAccount(deviceId).orEmpty().let { account ->
            HuaweiSettingsUiState(
                read(deviceId),
                takes(deviceId),
                takesStress = stress.takes(deviceId),
                forcible = forcing.forcible(deviceId),
                forced = forcing.forced(deviceId),
                stressCalibrated = stress.calibrated(deviceId),
                account = account,
                accountInput = account,
            ).withQuickReplies(quickReplies.takes(deviceId), quickReplies.text(deviceId))
        },
    )
    val state: StateFlow<HuaweiSettingsUiState> = _state.asStateFlow()

    private var saving: Job? = null
    private var calibrating: Job? = null

    /** Applies [change] and saves the result; a change made while one is sent replaces it, as it carries every choice. */
    fun update(change: (HuaweiChoices) -> HuaweiChoices) {
        val choices = change(_state.value.choices)
        _state.update { it.copy(choices = choices, saved = null) }
        saving?.cancel()
        saving = viewModelScope.launch(dispatchers.io) {
            val sent = runSuspendCatching { save(deviceId, choices) }.getOrDefault(false)
            _state.update { it.copy(saved = if (sent) HuaweiSettingsSaved.SENT else HuaweiSettingsSaved.KEPT) }
        }
    }

    /**
     * The stress switch: off, or on. On with a calibration kept goes as any choice. With none, the
     * band is switched on alone, as Huawei Health does; a band that wants a first measurement opens
     * the calibration, which switches it on when it ends well.
     */
    fun setStress(on: Boolean) {
        if (!on || _state.value.stressCalibrated) {
            update { it.copy(autoStress = on) }
            return
        }
        val before = _state.value.choices.autoStress
        _state.update { it.copy(choices = it.choices.copy(autoStress = true), saved = null) }
        saving?.cancel()
        saving = viewModelScope.launch(dispatchers.io) {
            when (runSuspendCatching { switchOn(deviceId) }.getOrDefault(HuaweiStressSwitch.NOT_REACHED)) {
                HuaweiStressSwitch.ON -> _state.update { it.copy(saved = HuaweiSettingsSaved.SENT) }
                HuaweiStressSwitch.NOT_REACHED -> _state.update { it.copy(saved = HuaweiSettingsSaved.KEPT) }
                HuaweiStressSwitch.NEEDS_CALIBRATION -> {
                    _state.update { it.copy(choices = it.choices.copy(autoStress = before)) }
                    openCalibration()
                }
            }
        }
    }

    /** Offers [commandId] though the band does not list it, or no longer: its setting shows above, or goes. */
    fun setForced(commandId: Int, on: Boolean) {
        viewModelScope.launch(dispatchers.io) {
            forcing.set(deviceId, commandId, on)
            _state.update { it.copy(takes = takesOf(deviceId), forced = forcing.forced(deviceId)) }
        }
    }

    fun openCalibration() {
        if (_state.value.calibration == null) _state.update { it.copy(calibration = HuaweiStressCalibrationUi.Intro) }
    }

    /** Measures for a minute on the band, and switches its stress measuring on from what came. */
    fun startCalibration() {
        if (calibrating?.isActive == true) return
        _state.update { it.copy(calibration = HuaweiStressCalibrationUi.Measuring(CALIBRATION_SECONDS)) }
        calibrating = viewModelScope.launch(dispatchers.io) {
            val outcome = runSuspendCatching {
                calibrate(deviceId) { left -> _state.update { it.copy(calibration = HuaweiStressCalibrationUi.Measuring(left)) } }
            }.getOrDefault(HuaweiStressOutcome.Unreachable)
            _state.update { state ->
                when (outcome) {
                    is HuaweiStressOutcome.Calibrated -> state.calibrated(HuaweiStressCalibrationUi.Done(outcome.score, outcome.level, kept = false))
                    is HuaweiStressOutcome.Kept -> state.calibrated(HuaweiStressCalibrationUi.Done(outcome.score, outcome.level, kept = true))
                    HuaweiStressOutcome.Unsteady -> state.copy(calibration = HuaweiStressCalibrationUi.Failed(unsteady = true))
                    HuaweiStressOutcome.Unreachable -> state.copy(calibration = HuaweiStressCalibrationUi.Failed(unsteady = false))
                }
            }
        }
    }

    /** Closes the calibration's sheet; a measurement under way is stopped, on the band too. */
    fun closeCalibration() {
        calibrating?.cancel()
        _state.update { it.copy(calibration = null) }
    }

    fun updateQuickRepliesInput(value: String) {
        _state.update { it.copy(quickRepliesInput = value, quickRepliesSaved = null) }
    }

    /** Keeps the replies in the field and sends them, or at the band's next link; an empty field brings the default ones back. */
    fun saveQuickReplies() {
        val input = _state.value.quickRepliesInput
        viewModelScope.launch(dispatchers.io) {
            val sent = runSuspendCatching { quickReplies.save(deviceId, input) }.getOrDefault(false)
            val kept = quickReplies.text(deviceId)
            _state.update { it.copy(quickReplies = kept, quickRepliesInput = kept, quickRepliesSaved = if (sent) HuaweiSettingsSaved.SENT else HuaweiSettingsSaved.KEPT) }
        }
    }

    private fun HuaweiSettingsUiState.calibrated(done: HuaweiStressCalibrationUi.Done) =
        copy(choices = choices.copy(autoStress = true), stressCalibrated = true, calibration = done)

    /** The Huawei ID as typed: its digits, as many as an ID has at most. */
    fun updateAccountInput(value: String) {
        _state.update { it.copy(accountInput = value.filter(Char::isDigit).take(HuaweiWatches.ACCOUNT_MAX_LENGTH), accountSaved = null) }
    }

    /**
     * Asks the wearer to confirm the Huawei ID in the field: told another account, a band asks to
     * erase its data and restart, so what it holds that was not synced yet is lost.
     */
    fun saveAccount() {
        if (_state.value.accountChanged) _state.update { it.copy(confirmingAccount = true) }
    }

    fun cancelAccount() {
        _state.update { it.copy(confirmingAccount = false) }
    }

    /** Keeps the Huawei ID in the field, or none for an empty one, and has the band told: the wearer confirmed it. */
    fun confirmAccount() {
        val account = _state.value.accountInput
        _state.update { it.copy(confirmingAccount = false) }
        if (account == _state.value.account) return
        _state.update { it.copy(account = account, accountSaved = null) }
        viewModelScope.launch(dispatchers.io) {
            val told = runSuspendCatching { saveAccount(deviceId, account.ifEmpty { null }) }.getOrDefault(false)
            _state.update { it.copy(accountSaved = if (told) HuaweiSettingsSaved.SENT else HuaweiSettingsSaved.KEPT) }
        }
    }
}

/** What the settings screen needs of a band's stress measuring: whether it has it, whether a calibration is kept, and the calibration itself. */
class HuaweiStressSetting(
    val takes: (String) -> Boolean = { false },
    val calibrated: (String) -> Boolean = { false },
    val calibrate: suspend (String, (Int) -> Unit) -> HuaweiStressOutcome = { _, _ -> HuaweiStressOutcome.Unreachable },
    /** Switches the band's stress measuring on without a calibration, where it takes that. */
    val switchOn: suspend (String) -> HuaweiStressSwitch = { HuaweiStressSwitch.NEEDS_CALIBRATION },
)

private const val CALIBRATION_SECONDS = 60

private fun HuaweiSettingsUiState.withQuickReplies(takes: Boolean, text: String) =
    copy(takesQuickReplies = takes, quickReplies = text, quickRepliesInput = text)

/** What the settings screen needs of a band's quick replies: whether it takes them, the list one a line, and its save (true when sent at once). */
class HuaweiQuickReplySetting(
    val takes: (String) -> Boolean = { false },
    val text: (String) -> String = { "" },
    val save: suspend (String, String) -> Boolean = { _, _ -> false },
)

/** The settings a band does not list, offered anyway at the wearer's word. */
class HuaweiForcing(
    val forcible: (String) -> Set<Int> = { emptySet() },
    val forced: (String) -> Set<Int> = { emptySet() },
    val set: (String, Int, Boolean) -> Unit = { _, _, _ -> },
)
