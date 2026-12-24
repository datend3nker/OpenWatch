package tech.mmarca.openwatch.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.data.repository.contract.BodyProfilePreferences
import tech.mmarca.openwatch.domain.preferences.SharedUnitChoice
import tech.mmarca.openwatch.domain.preferences.SharedUnits
import tech.mmarca.openwatch.domain.preferences.SystemUnitSystemProvider
import tech.mmarca.openwatch.domain.preferences.UnitSystem
import tech.mmarca.openwatch.domain.preferences.UnitSystemPreference
import tech.mmarca.openwatch.healthconnect.HealthConnectSyncSwitch

/**
 * The few app-wide preferences OpenWatch keeps: whether Health Connect writes
 * are paused, the declared body profile, the exercise type an imported
 * activity falls back to, whether setup was finished, and OpenWatch's own units. Plain
 * SharedPreferences, as every store in the device layer. What a device family reads from here
 * it reads through its own contract, which the app implements over this store (no family's
 * module is a dependency of this one).
 */
@Singleton
class OpenWatchPreferences(
    private val prefs: SharedPreferences,
    private val unitSystemProvider: SystemUnitSystemProvider,
    /** Whether a nap that is unambiguous skips the question until the wearer chooses: off in a debuggable build, on in a release one. */
    private val autoConfirmNapsDefault: Boolean = true,
    private val sharedUnits: SharedUnits = SharedUnits.NONE,
) : BodyProfilePreferences, HealthConnectSyncSwitch {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        unitSystemProvider: SystemUnitSystemProvider,
        sharedUnits: SharedUnits,
    ) : this(
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE),
        unitSystemProvider,
        autoConfirmNapsDefault = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0,
        sharedUnits = sharedUnits,
    )

    private val _healthConnectSyncEnabled = MutableStateFlow(prefs.getBoolean(KEY_HEALTH_CONNECT_SYNC_ENABLED, true))

    /** Off pauses every Health Connect write; the devices keep what they heard until it is on again. */
    override val healthConnectSyncEnabledFlow: StateFlow<Boolean> = _healthConnectSyncEnabled.asStateFlow()

    private val _writeRespiratoryRate = MutableStateFlow(prefs.getBoolean(KEY_WRITE_RESPIRATORY_RATE, true))

    /** Whether the watch's breathing rate is written to Health Connect. On by default; still marked experimental: not yet checked against a reference. */
    val writeRespiratoryRateFlow: StateFlow<Boolean> = _writeRespiratoryRate.asStateFlow()

    var writeRespiratoryRate: Boolean
        get() = _writeRespiratoryRate.value
        set(value) {
            prefs.edit { putBoolean(KEY_WRITE_RESPIRATORY_RATE, value) }
            _writeRespiratoryRate.value = value
        }

    private val _writeSleepBesideOthers = MutableStateFlow(prefs.getBoolean(KEY_WRITE_SLEEP_BESIDE_OTHERS, true))

    /**
     * Whether the watch's night and naps are written although another app (Samsung Health, Sleep
     * as Android) already wrote a session over them: Health Connect's data source priority then
     * decides which one apps show. On by default; off leaves the other app's session alone.
     */
    val writeSleepBesideOthersFlow: StateFlow<Boolean> = _writeSleepBesideOthers.asStateFlow()

    var writeSleepBesideOthers: Boolean
        get() = _writeSleepBesideOthers.value
        set(value) {
            prefs.edit { putBoolean(KEY_WRITE_SLEEP_BESIDE_OTHERS, value) }
            _writeSleepBesideOthers.value = value
        }

    private val _recordNapCandidates = MutableStateFlow(prefs.getBoolean(KEY_RECORD_NAP_CANDIDATES, false))

    /** Debug: whether each nap candidate is kept, with its evidence, in a CSV file on the phone. Off by default; the settings show it in a debug build only. */
    val recordNapCandidatesFlow: StateFlow<Boolean> = _recordNapCandidates.asStateFlow()

    var recordNapCandidates: Boolean
        get() = _recordNapCandidates.value
        set(value) {
            prefs.edit { putBoolean(KEY_RECORD_NAP_CANDIDATES, value) }
            _recordNapCandidates.value = value
        }

    private val _phoneFallbackRecording = MutableStateFlow(prefs.getBoolean(KEY_PHONE_FALLBACK_RECORDING, false))

    /**
     * Whether the phone records a user-started training itself (GPS, no heart rate) while its watch is out of reach.
     * Off by default: it needs the location grant and shows an ongoing notification while it runs.
     */
    val phoneFallbackRecordingFlow: StateFlow<Boolean> = _phoneFallbackRecording.asStateFlow()

    var phoneFallbackRecording: Boolean
        get() = _phoneFallbackRecording.value
        set(value) {
            prefs.edit { putBoolean(KEY_PHONE_FALLBACK_RECORDING, value) }
            _phoneFallbackRecording.value = value
        }

    private val _phoneGpsForWatch = MutableStateFlow(prefs.getBoolean(KEY_PHONE_GPS_FOR_WATCH, false))

    /**
     * Whether the phone gives a watch its positions during a training an app started, so the watch can leave its own GPS
     * off. Off by default: it needs the location grant and shows an ongoing notification while it runs.
     */
    val phoneGpsForWatchFlow: StateFlow<Boolean> = _phoneGpsForWatch.asStateFlow()

    var phoneGpsForWatch: Boolean
        get() = _phoneGpsForWatch.value
        set(value) {
            prefs.edit { putBoolean(KEY_PHONE_GPS_FOR_WATCH, value) }
            _phoneGpsForWatch.value = value
        }

    private val _autoConfirmUnambiguousNaps = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CONFIRM_NAPS, autoConfirmNapsDefault))

    /** Whether a nap that is unambiguous on every count is taken without the question ("Rückgängig" removes it). */
    val autoConfirmUnambiguousNapsFlow: StateFlow<Boolean> = _autoConfirmUnambiguousNaps.asStateFlow()

    var autoConfirmUnambiguousNaps: Boolean
        get() = _autoConfirmUnambiguousNaps.value
        set(value) {
            prefs.edit { putBoolean(KEY_AUTO_CONFIRM_NAPS, value) }
            _autoConfirmUnambiguousNaps.value = value
        }

    override var healthConnectSyncEnabled: Boolean
        get() = _healthConnectSyncEnabled.value
        set(value) {
            prefs.edit { putBoolean(KEY_HEALTH_CONNECT_SYNC_ENABLED, value) }
            _healthConnectSyncEnabled.value = value
        }

    private val _onboardingDone = MutableStateFlow(prefs.getBoolean(KEY_ONBOARDING_DONE, false))

    val onboardingDoneFlow: StateFlow<Boolean> = _onboardingDone.asStateFlow()

    var onboardingDone: Boolean
        get() = _onboardingDone.value
        set(value) {
            prefs.edit { putBoolean(KEY_ONBOARDING_DONE, value) }
            _onboardingDone.value = value
        }

    /**
     * OpenWatch's own units, chosen in Settings: the phone's region ([UnitSystemPreference.SYSTEM])
     * until the user picks one. A connected app that decides the units wins over it ([unitsDecidedBy]).
     */
    var unitSystemPreference: UnitSystemPreference
        get() = UnitSystemPreference.fromStorageValue(prefs.getString(KEY_UNIT_SYSTEM, null)) ?: UnitSystemPreference.SYSTEM
        set(value) = prefs.edit { putString(KEY_UNIT_SYSTEM, value.storageValue) }

    /** The connected app whose units the screens follow (OpenVitals), or null while OpenWatch's own hold. */
    fun unitsDecidedBy(): SharedUnitChoice? = sharedUnits.decided()

    /** What the screens show: the units a connected app decides while it does, else OpenWatch's own. */
    val unitSystem: UnitSystem
        get() = (sharedUnits.decided()?.preference ?: unitSystemPreference).resolve(unitSystemProvider::current)

    private val _bodyProfile = MutableStateFlow(readBodyProfile())

    override val bodyProfileFlow: Flow<BodyProfile> = _bodyProfile.asStateFlow()

    override fun bodyProfile(): BodyProfile = _bodyProfile.value

    override fun setBodyProfile(profile: BodyProfile) {
        val normalized = profile.normalized()
        prefs.edit {
            normalized.birthYear?.let { putInt(KEY_BODY_PROFILE_BIRTH_YEAR, it) }
                ?: remove(KEY_BODY_PROFILE_BIRTH_YEAR)
            normalized.weightKg?.let { putFloat(KEY_BODY_PROFILE_WEIGHT_KG, it.toFloat()) }
                ?: remove(KEY_BODY_PROFILE_WEIGHT_KG)
            normalized.heightCm?.let { putFloat(KEY_BODY_PROFILE_HEIGHT_CM, it.toFloat()) }
                ?: remove(KEY_BODY_PROFILE_HEIGHT_CM)
            normalized.restingHeartRateBpm?.let { putInt(KEY_BODY_PROFILE_RESTING_HR_BPM, it) }
                ?: remove(KEY_BODY_PROFILE_RESTING_HR_BPM)
            normalized.maxHeartRateBpm?.let { putInt(KEY_BODY_PROFILE_MAX_HR_BPM, it) }
                ?: remove(KEY_BODY_PROFILE_MAX_HR_BPM)
            normalized.sex?.let { putString(KEY_BODY_PROFILE_SEX, it.name) } ?: remove(KEY_BODY_PROFILE_SEX)
        }
        _bodyProfile.value = normalized
    }

    private fun readBodyProfile(): BodyProfile =
        BodyProfile(
            birthYear = prefs.getInt(KEY_BODY_PROFILE_BIRTH_YEAR, MISSING_INT).takeIf { it != MISSING_INT },
            weightKg = prefs.getFloat(KEY_BODY_PROFILE_WEIGHT_KG, MISSING_FLOAT)
                .takeIf { it != MISSING_FLOAT }?.toDouble(),
            heightCm = prefs.getFloat(KEY_BODY_PROFILE_HEIGHT_CM, MISSING_FLOAT)
                .takeIf { it != MISSING_FLOAT }?.toDouble(),
            restingHeartRateBpm = prefs.getInt(KEY_BODY_PROFILE_RESTING_HR_BPM, MISSING_INT).takeIf { it != MISSING_INT },
            maxHeartRateBpm = prefs.getInt(KEY_BODY_PROFILE_MAX_HR_BPM, MISSING_INT).takeIf { it != MISSING_INT },
            sex = prefs.getString(KEY_BODY_PROFILE_SEX, null)
                ?.let { name -> BiologicalSex.entries.firstOrNull { it.name == name } },
        ).normalized()

    /** The exercise type the last imported activity carried; an unnamed file takes it. */
    var lastActivityExerciseType: Int?
        get() = prefs.getInt(KEY_LAST_ACTIVITY_EXERCISE_TYPE, MISSING_INT).takeIf { it != MISSING_INT }
        set(value) {
            prefs.edit {
                if (value == null) remove(KEY_LAST_ACTIVITY_EXERCISE_TYPE) else putInt(KEY_LAST_ACTIVITY_EXERCISE_TYPE, value)
            }
        }

    /** A preferred exercise type, asked before [lastActivityExerciseType]. OpenWatch has no screen for it yet. */
    var favoriteActivityExerciseType: Int?
        get() = prefs.getInt(KEY_FAVORITE_ACTIVITY_EXERCISE_TYPE, MISSING_INT).takeIf { it != MISSING_INT }
        set(value) {
            prefs.edit {
                if (value == null) {
                    remove(KEY_FAVORITE_ACTIVITY_EXERCISE_TYPE)
                } else {
                    putInt(KEY_FAVORITE_ACTIVITY_EXERCISE_TYPE, value)
                }
            }
        }

    companion object {
        const val PREFS_FILE = "openwatch_prefs"
        private const val KEY_HEALTH_CONNECT_SYNC_ENABLED = "health_connect_sync_enabled"
        private const val KEY_WRITE_RESPIRATORY_RATE = "write_respiratory_rate"
        private const val KEY_WRITE_SLEEP_BESIDE_OTHERS = "write_sleep_beside_others"
        private const val KEY_RECORD_NAP_CANDIDATES = "record_nap_candidates"
        private const val KEY_PHONE_FALLBACK_RECORDING = "phone_fallback_recording"
        private const val KEY_PHONE_GPS_FOR_WATCH = "phone_gps_for_watch"
        private const val KEY_AUTO_CONFIRM_NAPS = "auto_confirm_unambiguous_naps"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_UNIT_SYSTEM = "unit_system"
        private const val KEY_BODY_PROFILE_BIRTH_YEAR = "body_profile_birth_year"
        private const val KEY_BODY_PROFILE_WEIGHT_KG = "body_profile_weight_kg"
        private const val KEY_BODY_PROFILE_HEIGHT_CM = "body_profile_height_cm"
        private const val KEY_BODY_PROFILE_RESTING_HR_BPM = "body_profile_resting_hr_bpm"
        private const val KEY_BODY_PROFILE_MAX_HR_BPM = "body_profile_max_hr_bpm"
        private const val KEY_BODY_PROFILE_SEX = "body_profile_sex"
        private const val KEY_LAST_ACTIVITY_EXERCISE_TYPE = "last_activity_exercise_type"
        private const val KEY_FAVORITE_ACTIVITY_EXERCISE_TYPE = "favorite_activity_exercise_type"
        private const val MISSING_INT = Int.MIN_VALUE
        private const val MISSING_FLOAT = Float.MIN_VALUE
    }
}
