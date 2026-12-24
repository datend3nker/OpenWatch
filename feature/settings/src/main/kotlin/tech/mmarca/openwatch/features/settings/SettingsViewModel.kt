package tech.mmarca.openwatch.features.settings

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import tech.mmarca.openwatch.core.presentation.AppDebuggable
import tech.mmarca.openwatch.core.presentation.AppVersionName
import tech.mmarca.openwatch.data.repository.OpenWatchPreferences
import tech.mmarca.openwatch.domain.preferences.UnitSystem
import tech.mmarca.openwatch.domain.preferences.UnitSystemPreference
import tech.mmarca.openwatch.features.watches.WatchNotificationsGateway
import tech.mmarca.openwatch.link.LinkElevationTiles

data class SettingsUiState(
    val syncEnabled: Boolean = true,
    /** Whether the system lets this app read notifications, for the watch forwarder. */
    val notificationAccessGranted: Boolean = false,
    val writeRespiratoryRate: Boolean = true,
    /** The phone records a user-started training itself, without heart rate, while its watch is out of reach. */
    val phoneFallbackRecording: Boolean = false,
    val phoneGpsForWatch: Boolean = false,
    val writeSleepBesideOthers: Boolean = true,
    /** A nap that is unambiguous on every count is taken without the question. */
    val autoConfirmNaps: Boolean = true,
    /** Debug: the nap candidates are kept in a CSV file on the phone. Shown only while [debugRows]. */
    val recordNapCandidates: Boolean = false,
    /** A debuggable build: the rows for debugging show. */
    val debugRows: Boolean = false,
    /** The units the screens show: the connected app's choice while it decides them, else OpenWatch's own. */
    val unitSystemPreference: UnitSystemPreference = UnitSystemPreference.SYSTEM,
    /** What [unitSystemPreference] comes to, for "Currently metric" under System. */
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    /** The connected app that decides the units (OpenVitals), or null while OpenWatch's own choice holds. */
    val unitsDecidedBy: String? = null,
    /** How many elevation tiles a connected app (OpenVitals) handed over; a Garmin activity's altitudes come from them. */
    val elevationTiles: Int = 0,
    /** The app that handed them over, or null with no tiles. */
    val elevationTilesFrom: String? = null,
    val versionName: String = "",
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val preferences: OpenWatchPreferences,
    private val notifications: WatchNotificationsGateway,
    private val elevation: LinkElevationTiles,
    @AppVersionName versionName: String,
    @AppDebuggable private val debuggable: Boolean = false,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            syncEnabled = preferences.healthConnectSyncEnabled,
            writeRespiratoryRate = preferences.writeRespiratoryRate,
            phoneFallbackRecording = preferences.phoneFallbackRecording,
            phoneGpsForWatch = preferences.phoneGpsForWatch,
            writeSleepBesideOthers = preferences.writeSleepBesideOthers,
            autoConfirmNaps = preferences.autoConfirmUnambiguousNaps,
            recordNapCandidates = preferences.recordNapCandidates,
            debugRows = debuggable,
            versionName = versionName,
        ).withUnits().withElevation(),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    fun refresh() {
        _uiState.update {
            it.copy(
                syncEnabled = preferences.healthConnectSyncEnabled,
                writeRespiratoryRate = preferences.writeRespiratoryRate,
                writeSleepBesideOthers = preferences.writeSleepBesideOthers,
                notificationAccessGranted = notifications.isNotificationAccessGranted(),
            ).withUnits().withElevation()
        }
    }

    /** OpenWatch's own units; ignored while a connected app decides them, as the screen shows. */
    fun setUnitSystemPreference(preference: UnitSystemPreference) {
        if (preferences.unitsDecidedBy() != null) return
        preferences.unitSystemPreference = preference
        _uiState.update { it.withUnits() }
    }

    private fun SettingsUiState.withUnits(): SettingsUiState {
        val decided = preferences.unitsDecidedBy()
        return copy(
            unitSystemPreference = decided?.preference ?: preferences.unitSystemPreference,
            unitSystem = preferences.unitSystem,
            unitsDecidedBy = decided?.appLabel,
        )
    }

    /** The tiles as held now: they arrive while OpenVitals is open, so a return to this screen reads them again. */
    private fun SettingsUiState.withElevation(): SettingsUiState {
        val status = elevation.status.value
        return copy(elevationTiles = status.tileCount, elevationTilesFrom = status.fromApp)
    }

    fun setSyncEnabled(enabled: Boolean) {
        preferences.healthConnectSyncEnabled = enabled
        _uiState.update { it.copy(syncEnabled = enabled) }
    }

    fun setWriteRespiratoryRate(enabled: Boolean) {
        preferences.writeRespiratoryRate = enabled
        _uiState.update { it.copy(writeRespiratoryRate = enabled) }
    }

    fun setPhoneGpsForWatch(enabled: Boolean) {
        preferences.phoneGpsForWatch = enabled
        _uiState.update { it.copy(phoneGpsForWatch = enabled) }
    }

    fun setPhoneFallbackRecording(enabled: Boolean) {
        preferences.phoneFallbackRecording = enabled
        _uiState.update { it.copy(phoneFallbackRecording = enabled) }
    }

    fun setWriteSleepBesideOthers(enabled: Boolean) {
        preferences.writeSleepBesideOthers = enabled
        _uiState.update { it.copy(writeSleepBesideOthers = enabled) }
    }

    fun setAutoConfirmNaps(enabled: Boolean) {
        preferences.autoConfirmUnambiguousNaps = enabled
        _uiState.update { it.copy(autoConfirmNaps = enabled) }
    }

    fun setRecordNapCandidates(enabled: Boolean) {
        preferences.recordNapCandidates = enabled
        _uiState.update { it.copy(recordNapCandidates = enabled) }
    }
}
