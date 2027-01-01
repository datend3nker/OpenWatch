package tech.mmarca.openwatch.wear

import android.content.Context
import android.content.SharedPreferences
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.annotation.Keep
import androidx.core.content.edit
import java.time.DayOfWeek
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkPreferences as Preferences

/**
 * The choices made on the watch's status screen, kept on the watch.
 *
 * - [heartRateDay]: how often the heart rate is measured outside bedtime
 *   mode, every 10 seconds (the default, as in OpenVitals) or power save.
 *   Bedtime mode always measures at the full rate, because the sleep
 *   pipeline reads every sample (`HeartRateSchedule`).
 * - [heartRateSource] and [hrvSource]: the raw Android sensors by default.
 *   The Samsung Health Platform is offered only on a watch that has it, and
 *   only by choice, because outside the platform's Developer Mode the
 *   platform asks Samsung about this app before it answers, and the app
 *   cannot tell which mode is on.
 * - [unitSystem]: how the screens and tiles show a reading, chosen in the
 *   watch's settings or on the phone; metric until the wearer chooses.
 * - `auto_pause` and `auto_detect` ([WatchPreferences.autoPause],
 *   [WatchPreferences.autoDetect]): a workout's pause by itself and the
 *   offer of a walk or run seen in the step minutes, or of a ride seen in the
 *   heart rate (with the phone's maximum), both on by default.
 * - `gps_saver` ([WatchPreferences.gpsSaver]): every workout with a route in
 *   the GPS saving mode (`GpsSaver`); off by default, and always on for skiing.
 * - `sweat_loss` ([WatchPreferences.sweatLoss]): a run's or a walk's sweat
 *   loss estimate, where the watch lists one; off by default.
 * - `move_reminder` ([WatchPreferences.moveReminder]): a reminder to move
 *   after fifty minutes of sitting by day (`MoveReminder`); on by default.
 * - `sleep_rating_prompt` ([WatchPreferences.sleepRatingPrompt]): one notification
 *   in the morning asking for the night's rating (`SleepRatingPrompt`); on by default.
 * - `pool_length` ([WatchPreferences.poolLengthMetres]): the pool a swim is
 *   in, 25 or 50 metres, which turns its lengths into a distance; 25 by default.
 */
internal object WearSettings {

    /** Defined in `:wear:recording-core`, which [RecorderPlan] and [WatchPreferences] live in. */
    typealias Source = MeasurementSource

    private const val PREFS = "wear_settings"
    private const val KEY_HEART_RATE_DAY = "heart_rate_day"
    private const val KEY_HEART_RATE_SOURCE = "heart_rate_source"
    private const val KEY_HRV_SOURCE = "hrv_source"
    /** The install time of the build a synced hold lost minutes under; a newer build tries again. */
    private const val KEY_SYNCED_HOLD_FAILED = "synced_hold_failed"
    private const val KEY_SKIN_TEMPERATURE = "skin_temperature"
    private const val KEY_SKIN_ALL_DAY = "skin_all_day"
    private const val KEY_SPO2 = "spo2_at_night"
    private const val KEY_MAX_HEART_RATE = "max_heart_rate"
    private const val KEY_RESTING_HEART_RATE = "resting_heart_rate"

    /** The body profile the phone sent: the weight in 100 g, the height in cm, the birth year, `0` for none; the sex `f` or `m`, absent for none. */
    private const val KEY_WEIGHT_HG = "body_weight_hg"
    private const val KEY_HEIGHT_CM = "body_height_cm"
    private const val KEY_BIRTH_YEAR = "birth_year"
    private const val KEY_SEX = "sex"
    private const val SEX_FEMALE = "f"
    private const val SEX_MALE = "m"

    /** A [UnitSystem] name; written only when the wearer chooses. */
    private const val KEY_UNIT_SYSTEM = "unit_system"

    /** Whether a workout pauses by itself, and whether a walk, run or ride is offered as one; both on until the wearer switches them off. */
    private const val KEY_AUTO_PAUSE = "auto_pause"
    private const val KEY_PLATFORM_MOTION = "platform_motion"
    private const val KEY_AUTO_DETECT = "auto_detect"
    private const val KEY_NIGHT_HRV = "night_hrv"
    private const val KEY_PULSE_WAVE_LOG = "pulse_wave_log"
    private const val KEY_DAYTIME_HRV = "daytime_hrv"
    private const val KEY_RECORD_MOTION = "record_motion"
    private const val KEY_RUNNING_DYNAMICS = "running_dynamics"
    private const val KEY_POOL_LENGTH = "pool_length"
    private const val KEY_AUTO_START = "auto_start_workout"
    private const val KEY_MOVE_REMINDER = "move_reminder"
    private const val KEY_MOVE_START_HOUR = "move_reminder_start_hour"
    private const val KEY_MOVE_END_HOUR = "move_reminder_end_hour"
    /** The weekdays as bits, Monday the lowest. */
    private const val KEY_MOVE_DAYS = "move_reminder_days"
    private const val ALL_DAYS = 0b111_1111
    private const val KEY_GPS_SAVER = "gps_saver"
    private const val KEY_SLEEP_RATING_PROMPT = "sleep_rating_prompt"
    private const val KEY_MOVE_PAUSED_UNTIL = "move_reminder_paused_until"
    private const val KEY_SWEAT_LOSS = "sweat_loss"
    private const val KEY_GOAL_STEPS = "goal_steps"
    private const val KEY_GOAL_KCAL = "goal_kcal"
    private const val KEY_GOAL_WATER = "goal_water"

    fun heartRateDay(context: Context): HeartRateInterval =
        prefs(context).getString(KEY_HEART_RATE_DAY, null)?.let(HeartRateInterval::fromWire)
            ?.takeIf { it != HeartRateInterval.OFF } ?: HeartRateInterval.EVERY_10_SECONDS

    fun setHeartRateDay(context: Context, interval: HeartRateInterval) {
        prefs(context).edit().putString(KEY_HEART_RATE_DAY, interval.wire).apply()
    }

    fun heartRateSource(context: Context): Source = source(context, KEY_HEART_RATE_SOURCE)

    fun setHeartRateSource(context: Context, source: Source) = setSource(context, KEY_HEART_RATE_SOURCE, source)

    fun hrvSource(context: Context): Source = source(context, KEY_HRV_SOURCE)

    fun setHrvSource(context: Context, source: Source) = setSource(context, KEY_HRV_SOURCE, source)

    /**
     * How a sleep hold keeps every minute whole: true with the heart rate's
     * wake-ups and a flush of every sensor at each ([SensorWakeSync]), which
     * lets the processor sleep in between; false with a lasting wake lock.
     * Nobody chooses it: synced wherever the heart rate sensor wakes the
     * processor, until a hold loses minutes ([SyncedHoldCheck]). The recorder
     * also falls back to the lock while the heart rate is not dense.
     */
    fun syncedSleepHold(context: Context): Boolean =
        hasWakeUpHeartRate(context) && prefs(context).getLong(KEY_SYNCED_HOLD_FAILED, -1) != installedAt(context)

    /** A synced hold lost minutes on this watch: the lock from now on. */
    fun noteSyncedHoldFailed(context: Context) {
        prefs(context).edit().putLong(KEY_SYNCED_HOLD_FAILED, installedAt(context)).apply()
    }

    private fun installedAt(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime

    /** Whether the watch's heart rate sensor has a wake-up variant, the one [SensorHeartRateSource] registers. */
    private fun hasWakeUpHeartRate(context: Context): Boolean =
        (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_HEART_RATE, true) != null

    /** Skin temperature at night: the Samsung platform or, on Pixel, the raw sensor. Off by default. */
    fun skinTemperature(context: Context): Boolean = prefs(context).getBoolean(KEY_SKIN_TEMPERATURE, false)

    fun setSkinTemperature(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_SKIN_TEMPERATURE, on).apply()
    }

    /** SpO2 spot measurements at night from the Samsung platform, the only source. Off by default. */
    fun spo2AtNight(context: Context): Boolean = prefs(context).getBoolean(KEY_SPO2, false)

    fun setSpo2AtNight(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPO2, on).apply()
    }

    /** The maximum heart rate the phone sent for the zones; null for none. */
    fun maxHeartRate(context: Context): Int? = prefs(context).getInt(KEY_MAX_HEART_RATE, 0).takeIf { it > 0 }

    /** The resting heart rate the phone sent for the zones; null for none. */
    fun restingHeartRate(context: Context): Int? = prefs(context).getInt(KEY_RESTING_HEART_RATE, 0).takeIf { it > 0 }

    /** The wearer's unit system; metric until one is chosen, or for a name this build does not know. */
    fun unitSystem(context: Context): UnitSystem {
        val stored = prefs(context).getString(KEY_UNIT_SYSTEM, null)
        return UnitSystem.entries.firstOrNull { it.name == stored } ?: UnitSystem.METRIC
    }

    fun setUnitSystem(context: Context, unitSystem: UnitSystem) {
        prefs(context).edit { putString(KEY_UNIT_SYSTEM, unitSystem.name) }
    }

    /** Every setting in one value, for the phone's `GET_PREF` and the screens. */
    fun read(context: Context): WatchPreferences = WatchPreferences(
        heartRateDay = heartRateDay(context),
        heartRateSource = heartRateSource(context),
        hrvSource = hrvSource(context),
        skinTemperature = skinTemperature(context),
        skinAllDay = prefs(context).getBoolean(KEY_SKIN_ALL_DAY, false),
        spo2AtNight = spo2AtNight(context),
        maxHeartRate = maxHeartRate(context),
        restingHeartRate = restingHeartRate(context),
        unitSystem = unitSystem(context),
        weightHectograms = positive(context, KEY_WEIGHT_HG),
        heightCm = positive(context, KEY_HEIGHT_CM),
        birthYear = positive(context, KEY_BIRTH_YEAR),
        sex = when (prefs(context).getString(KEY_SEX, null)) {
            SEX_FEMALE -> BiologicalSex.FEMALE
            SEX_MALE -> BiologicalSex.MALE
            else -> null
        },
        autoPause = prefs(context).getBoolean(KEY_AUTO_PAUSE, true),
        autoDetect = prefs(context).getBoolean(KEY_AUTO_DETECT, true),
        nightHrv = prefs(context).getBoolean(KEY_NIGHT_HRV, true),
        pulseWaveLog = prefs(context).getBoolean(KEY_PULSE_WAVE_LOG, false),
        daytimeHrv = prefs(context).getBoolean(KEY_DAYTIME_HRV, false),
        recordMotion = prefs(context).getBoolean(KEY_RECORD_MOTION, false),
        runningDynamics = prefs(context).getBoolean(KEY_RUNNING_DYNAMICS, true),
        poolLengthMetres = prefs(context).getInt(KEY_POOL_LENGTH, Preferences.POOL_LENGTHS.first()).takeIf { it in Preferences.POOL_LENGTHS }
            ?: Preferences.POOL_LENGTHS.first(),
        autoStartWorkout = prefs(context).getBoolean(KEY_AUTO_START, false),
        sweatLoss = prefs(context).getBoolean(KEY_SWEAT_LOSS, false),
        platformMotion = prefs(context).getBoolean(KEY_PLATFORM_MOTION, true),
        moveReminder = prefs(context).getBoolean(KEY_MOVE_REMINDER, true),
        moveHours = moveHours(context),
        gpsSaver = prefs(context).getBoolean(KEY_GPS_SAVER, false),
        sleepRatingPrompt = prefs(context).getBoolean(KEY_SLEEP_RATING_PROMPT, true),
        stepGoal = goal(context, KEY_GOAL_STEPS, WatchPreferences.DEFAULT_STEP_GOAL),
        activeKcalGoal = goal(context, KEY_GOAL_KCAL, WatchPreferences.DEFAULT_ACTIVE_KCAL_GOAL),
        waterGoalMl = goal(context, KEY_GOAL_WATER, WatchPreferences.DEFAULT_WATER_GOAL_ML) ?: WatchPreferences.DEFAULT_WATER_GOAL_ML,
    )

    /**
     * Stores every setting of [preferences], for the phone's `SET_PREF`. The
     * phone changes one setting at a time and this writes them all, so the
     * sleep hold is recorded as a choice only when it changed.
     */
    private val updateLock = Any()

    /** Reads, edits and writes the whole record under one lock, so the watch's and the phone's edits do not overwrite each other. */
    fun update(context: Context, edit: (WatchPreferences) -> WatchPreferences): WatchPreferences = synchronized(updateLock) {
        val held = read(context)
        edit(held).also { if (it != held) write(context, it) }
    }

    fun write(context: Context, preferences: WatchPreferences) {
        setHeartRateDay(context, preferences.heartRateDay)
        setHeartRateSource(context, preferences.heartRateSource)
        setHrvSource(context, preferences.hrvSource)
        setSkinTemperature(context, preferences.skinTemperature)
        setSpo2AtNight(context, preferences.spo2AtNight)
        prefs(context).edit()
            .putInt(KEY_MAX_HEART_RATE, preferences.maxHeartRate ?: 0)
            .putInt(KEY_RESTING_HEART_RATE, preferences.restingHeartRate ?: 0)
            .putInt(KEY_WEIGHT_HG, preferences.weightHectograms ?: 0)
            .putInt(KEY_HEIGHT_CM, preferences.heightCm ?: 0)
            .putInt(KEY_BIRTH_YEAR, preferences.birthYear ?: 0)
            .putBoolean(KEY_AUTO_PAUSE, preferences.autoPause)
            .putBoolean(KEY_AUTO_DETECT, preferences.autoDetect)
            .putBoolean(KEY_NIGHT_HRV, preferences.nightHrv)
            .putBoolean(KEY_PULSE_WAVE_LOG, preferences.pulseWaveLog)
            .putBoolean(KEY_DAYTIME_HRV, preferences.daytimeHrv)
            .putBoolean(KEY_RECORD_MOTION, preferences.recordMotion)
            .putBoolean(KEY_RUNNING_DYNAMICS, preferences.runningDynamics)
            .putInt(KEY_POOL_LENGTH, preferences.poolLengthMetres)
            .putBoolean(KEY_AUTO_START, preferences.autoStartWorkout)
            .putBoolean(KEY_SWEAT_LOSS, preferences.sweatLoss)
            .putBoolean(KEY_SKIN_ALL_DAY, preferences.skinAllDay)
            .putBoolean(KEY_PLATFORM_MOTION, preferences.platformMotion)
            .putBoolean(KEY_MOVE_REMINDER, preferences.moveReminder)
            .putInt(KEY_MOVE_START_HOUR, preferences.moveHours.startHour)
            .putInt(KEY_MOVE_END_HOUR, preferences.moveHours.endHour)
            .putInt(KEY_MOVE_DAYS, preferences.moveHours.days.sumOf { 1 shl it.ordinal })
            .putBoolean(KEY_GPS_SAVER, preferences.gpsSaver)
            .putBoolean(KEY_SLEEP_RATING_PROMPT, preferences.sleepRatingPrompt)
            .putInt(KEY_GOAL_STEPS, preferences.stepGoal ?: 0)
            .putInt(KEY_GOAL_KCAL, preferences.activeKcalGoal ?: 0)
            .putInt(KEY_GOAL_WATER, preferences.waterGoalMl)
            .apply {
                // Switched on again, the move reminder comes back at once, whatever was paused.
                if (preferences.moveReminder && !prefs(context).getBoolean(KEY_MOVE_REMINDER, true)) remove(KEY_MOVE_PAUSED_UNTIL)
                when (preferences.sex) {
                    BiologicalSex.FEMALE -> putString(KEY_SEX, SEX_FEMALE)
                    BiologicalSex.MALE -> putString(KEY_SEX, SEX_MALE)
                    null -> remove(KEY_SEX)
                }
            }
            .apply()
        // Like the sleep hold, kept only once chosen: a write of the other settings leaves it unset.
        if (preferences.unitSystem != unitSystem(context)) setUnitSystem(context, preferences.unitSystem)
    }

    private fun moveHours(context: Context): MoveHours {
        val prefs = prefs(context)
        val days = prefs.getInt(KEY_MOVE_DAYS, ALL_DAYS)
        return MoveHours(
            startHour = prefs.getInt(KEY_MOVE_START_HOUR, MoveHours.DEFAULT_START_HOUR),
            endHour = prefs.getInt(KEY_MOVE_END_HOUR, MoveHours.DEFAULT_END_HOUR),
            days = DayOfWeek.entries.filter { days and (1 shl it.ordinal) != 0 }.toSet(),
        )
    }

    private fun positive(context: Context, key: String): Int? = prefs(context).getInt(key, 0).takeIf { it > 0 }

    /** A stored goal, [default] before the phone set one, null for a stored `0` (no goal). */
    private fun goal(context: Context, key: String, default: Int): Int? {
        val prefs = prefs(context)
        return if (prefs.contains(key)) prefs.getInt(key, 0).takeIf { it > 0 } else default
    }

    private fun source(context: Context, key: String): Source {
        val stored = prefs(context).getString(key, null)
        return Source.entries.firstOrNull { it.name == stored } ?: Source.RAW_SENSOR
    }

    private fun setSource(context: Context, key: String, source: Source) {
        prefs(context).edit().putString(key, source.name).apply()
    }

    /**
     * The move reminder waits until this time (epoch millis; 0 for not paused): the wearer paused it for the day on its
     * screen. Switching the reminder off and on ends the pause ([write]). On the watch only, not a link token and not a
     * [WatchPreferences] field, so the phone neither sees nor sets it.
     */
    fun moveReminderPausedUntil(context: Context): Long = prefs(context).getLong(KEY_MOVE_PAUSED_UNTIL, 0L)

    fun pauseMoveReminderUntil(context: Context, untilMillis: Long) {
        prefs(context).edit { putLong(KEY_MOVE_PAUSED_UNTIL, untilMillis) }
    }

    /** [moveReminderPausedUntil] as it changes, its present value first. */
    fun moveReminderPause(context: Context): Flow<Long> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(moveReminderPausedUntil(context)) }
        prefs(context).registerOnSharedPreferenceChangeListener(listener)
        trySend(moveReminderPausedUntil(context))
        // SharedPreferences keeps its listeners weakly: this holds it for as long as the flow is collected.
        awaitClose { prefs(context).unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate().distinctUntilChanged()

    internal fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Every setting as one [StateFlow] that follows each write: the wearer's on
 * the status screen and the phone's `SET_PREF` alike, since both end in
 * [WearSettings]' preferences file. One per process ([WearGraph.settings]);
 * build it off the main thread, since the first read loads the file.
 */
internal class WearSettingsState(private val context: Context) {

    private val flow = MutableStateFlow(WearSettings.read(context))

    val state: StateFlow<WatchPreferences> = flow.asStateFlow()

    // SharedPreferences keeps its listeners weakly: this field holds this one. Called on the main thread.
    // R8 drops a field that only the constructor reads, and with it went the listener at the first
    // garbage collection: a release build's settings stopped following writes, so a tap on a setting
    // saved it and the screen still showed the old one (0.8.0). @Keep holds the field in every build.
    @field:Keep
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> flow.value = WearSettings.read(context) }

    init {
        WearSettings.prefs(context).registerOnSharedPreferenceChangeListener(listener)
        // A write between the first read and the registration is not missed.
        flow.value = WearSettings.read(context)
    }
}
