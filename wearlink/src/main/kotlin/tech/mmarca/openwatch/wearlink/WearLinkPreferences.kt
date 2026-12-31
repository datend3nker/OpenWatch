package tech.mmarca.openwatch.wearlink

/**
 * The settings the phone may read with `GET_PREF` and change with
 * `SET_PREF`: the watch's own (`WearSettings` on the watch). Opaque
 * tokens on the wire; the watch refuses an unknown key or value. The
 * read-only keys say what the watch can offer.
 */
object WearLinkPreferences {
    /** The heart rate outside bedtime mode. Values are `HeartRateInterval.wire` (`10`, `600`). */
    const val HEART_RATE_DAY: String = "hr_day"

    /** Where the heart rate comes from. [SENSOR] / [SAMSUNG]. */
    const val HEART_RATE_SOURCE: String = "hr_source"

    /** Where the night HRV windows' beats come from. [SENSOR] / [SAMSUNG]. */
    const val HRV_SOURCE: String = "hrv_source"

    /** How a sleep hold keeps the minutes whole. [LOCK] / [SYNCED]. */
    const val SLEEP_HOLD: String = "sleep_hold"

    /** Skin temperature at night, from the Samsung platform or Pixel's raw sensor. [OFF] / [ON]. */
    const val SKIN_TEMPERATURE: String = "skin"

    /**
     * Skin temperature all day while the watch is worn, not only asleep, where the watch's source can
     * (a Pixel Watch's sensor). The daytime readings stay on the watch. [OFF] / [ON]; an older watch
     * sends no token.
     */
    const val SKIN_ALL_DAY: String = "skin_all_day"

    /** SpO2 spot measurements at night from the Samsung platform. [OFF] / [ON]. */
    const val SPO2: String = "spo2"

    /** The zones' maximum and resting heart rate from the profile, whole bpm; `0` for none. */
    const val HEART_RATE_MAX: String = "hr_max"
    const val HEART_RATE_REST: String = "hr_rest"

    /**
     * The body profile a workout's figures need on the watch, from the phone: the weight in
     * 100 g, the height in whole cm, the birth year; `0` for none. The phone sends them beside
     * the zones' heart rates.
     */
    const val BODY_WEIGHT: String = "body_hg"
    const val BODY_HEIGHT: String = "body_cm"
    const val BIRTH_YEAR: String = "birth_year"

    /** The profile's sex, which the energy and the training load read. [FEMALE] / [MALE], or [OFF] for none. */
    const val SEX: String = "sex"

    /**
     * The daily goals the watch draws its rings against: steps, active energy in kcal, water in ml,
     * each a whole number. [OFF] (`0`) is no step or energy goal; a water goal is always there.
     */
    const val GOAL_STEPS: String = "goal_steps"
    const val GOAL_ACTIVE_KCAL: String = "goal_kcal"
    const val GOAL_WATER_ML: String = "goal_water"

    /** As wide as OpenLink's goal keys (`goal.steps`, `goal.active_calories_kcal`, `goal.water_ml`), so a goal another app shares always fits. */
    val STEP_GOAL_RANGE: IntRange = 100..100_000
    val ACTIVE_KCAL_GOAL_RANGE: IntRange = 10..5_000
    val WATER_GOAL_RANGE: IntRange = 100..10_000

    /** A run or a ride with a route pauses by itself when the wearer stops. [OFF] / [ON]. */
    const val AUTO_PAUSE: String = "auto_pause"

    /** The watch offers to record a walk, a run or a ride it sees on its own. [OFF] / [ON]. */
    const val AUTO_DETECT: String = "auto_detect"

    /** The night's HRV windows. [OFF] / [ON]. */
    const val NIGHT_HRV: String = "night_hrv"

    /** Short PPG windows at rest every 15 minutes in the day, their pulse-wave features kept for study. [OFF] / [ON]; off until the wearer switches it on. */
    const val PULSE_WAVE_LOG: String = "pulse_wave_log"
    /** Short HRV windows by day, from a still wrist. [OFF] / [ON]; off by default. */
    const val DAYTIME_HRV: String = "daytime_hrv"

    /** A workout the watch detects starts and ends by itself. [OFF] / [ON]. */
    const val AUTO_START: String = "auto_start"

    /** A run or a pool swim is analysed from the motion sensors once it ends (the sport analysis). [OFF] / [ON]. */
    const val RUNNING_DYNAMICS: String = "run_dynamics"

    /**
     * The pool a swim is in, in metres: [POOL_LENGTHS], which turn its lengths into a distance. An
     * older watch sends no token; the phone then shows no such setting.
     */
    const val POOL_LENGTH: String = "pool_length"
    val POOL_LENGTHS: List<Int> = listOf(25, 50)

    /**
     * The reminder to move after long sitting. [OFF] / [ON]. An older watch sends neither this nor
     * the hours and days below.
     */
    const val MOVE_REMINDER: String = "move_reminder"

    /** The hour of the day the move reminder may come from, `0` to `23` and before [MOVE_END_HOUR]. */
    const val MOVE_START_HOUR: String = "move_start"

    /** The hour the move reminder ends at, `1` to `24` (midnight) and after [MOVE_START_HOUR]. */
    const val MOVE_END_HOUR: String = "move_end"

    /** Whether the move reminder comes on the weekday [isoDay], `1` (Monday) to `7`. [OFF] / [ON]. */
    fun moveDay(isoDay: Int): String = "$MOVE_DAY_PREFIX$isoDay"

    const val MOVE_DAY_PREFIX: String = "move_day_"

    /** A workout keeps its raw motion readings in a file, for study. [OFF] / [ON]. */
    const val RECORD_MOTION: String = "record_motion"

    /** A run or a walk asks the watch's service for its sweat loss. [OFF] / [ON]. */
    const val SWEAT_LOSS: String = "sweat_loss"

    /** The sleep minutes read the wrist's movement from the vendor's own collector. [OFF] / [ON]. */
    const val PLATFORM_MOTION: String = "platform_motion"

    /**
     * How the watch's screens and tiles show a reading. [METRIC] / [IMPERIAL]. An older watch
     * sends none of these three tokens; the phone then shows none of them.
     */
    const val UNIT_SYSTEM: String = "units"
    const val METRIC: String = "metric"
    const val IMPERIAL: String = "imperial"

    /** Read only: whether the watch has the Samsung Health Platform. [OFF] / [ON]. */
    const val SAMSUNG_AVAILABLE: String = "samsung"

    /**
     * Read only: whether the watch carries the raw skin-temperature sensor (the Pixel's),
     * independent of [SAMSUNG_AVAILABLE]. An older watch sends no token at all; the phone
     * then reads the absence as [OFF].
     */
    const val SKIN_SENSOR: String = "skin_sensor"

    /** Read only: whether the watch holds the permission its skin temperature needs. [OFF] / [ON]. */
    const val SKIN_GRANTED: String = "skin_granted"

    /** Read only: whether the watch holds the permission its SpO2 needs. [OFF] / [ON]. */
    const val SPO2_GRANTED: String = "spo2_granted"

    const val SENSOR: String = "sensor"
    const val SAMSUNG: String = "samsung"

    /** The Samsung platform's green PPG, analysed on the watch. A value of [HRV_SOURCE] only. */
    const val SAMSUNG_PPG: String = "samsung_ppg"
    const val LOCK: String = "lock"
    const val SYNCED: String = "synced"
    const val FEMALE: String = "f"
    const val MALE: String = "m"
    const val OFF: String = "0"
    const val ON: String = "1"
}
