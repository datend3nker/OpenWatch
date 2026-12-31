package tech.mmarca.openwatch.wear

import java.time.DayOfWeek
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.insights.MetricDailyGoalKey
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkPreferences as Preferences

/** The watch's settings in one value, as [WearSettings] keeps them. */
data class WatchPreferences(
    val heartRateDay: HeartRateInterval,
    val heartRateSource: MeasurementSource,
    val hrvSource: MeasurementSource,
    val syncedSleepHold: Boolean,
    val skinTemperature: Boolean,
    val spo2AtNight: Boolean,
    /**
     * With [skinTemperature] on, it records all day while the watch is worn, where the source can
     * ([WatchAbilities.skinAllDay]); the daytime readings stay on the watch. Off until the wearer switches it on.
     */
    val skinAllDay: Boolean = false,
    /** The zones' maximum and resting heart rate from the phone; null for none. */
    val maxHeartRate: Int? = null,
    val restingHeartRate: Int? = null,
    /** How the screens and tiles show a reading, chosen on the watch or the phone. */
    val unitSystem: UnitSystem = UnitSystem.METRIC,
    /** The body profile a workout's figures need, from the phone: the weight in 100 g, the height in cm, the birth year; null for none. */
    val weightHectograms: Int? = null,
    val heightCm: Int? = null,
    val birthYear: Int? = null,
    val sex: BiologicalSex? = null,
    /** A run or a ride with a route pauses by itself when the wearer stops (`AutoPause`). */
    val autoPause: Boolean = true,
    /**
     * The watch offers to record a walk or a run it sees in the step minutes, or a ride it sees in the heart rate
     * (only with a maximum from the phone, for the zones), `ActivityDetector`.
     */
    val autoDetect: Boolean = true,
    /** The night's HRV windows (the raw PPG for five minutes, a few times a night), which give the breathing rate too. Off saves their power. */
    val nightHrv: Boolean = true,
    /** Short PPG windows at rest in the day, their pulse-wave features kept ([PulseWaveSchedule]). Off by default. */
    val pulseWaveLog: Boolean = false,
    /** Short HRV windows by day, each only from a still wrist, a few an hour at most; they cost power, so off by default. */
    val daytimeHrv: Boolean = false,
    /**
     * A walk, a run or a ride the watch sees ([autoDetect]) starts recording by itself, from where it began, and
     * ends by itself when the wearer has stopped. Off: the watch offers it in a notification.
     */
    val autoStartWorkout: Boolean = false,
    /** Whether a workout also keeps its raw accelerometer and gyroscope readings in a file (for study; off). */
    val recordMotion: Boolean = false,
    /**
     * The sport analysis: a run works out its dynamics (cadence, contact, impact, arm swing) and a pool
     * swim its lengths, strokes and stroke from the motion sensors once it ends.
     */
    val runningDynamics: Boolean = true,
    /** The pool a swim is in, in metres, one of [Preferences.POOL_LENGTHS]: its lengths make its distance. */
    val poolLengthMetres: Int = Preferences.POOL_LENGTHS.first(),
    /**
     * A run or a walk asks the watch's service for its sweat loss, kept with the workout (`WorkoutSweatLoss`),
     * where the watch lists the estimate. Off until the wearer switches it on.
     */
    val sweatLoss: Boolean = false,
    /** A reminder to move after fifty minutes of sitting by day (`MoveReminder`). */
    val moveReminder: Boolean = true,
    /** The hours and weekdays the move reminder may come in. */
    val moveHours: MoveHours = MoveHours(),
    /** One low-key notification in the morning asking for the night's 1 to 5 rating (`SleepRatingPrompt`). On the watch only. */
    val sleepRatingPrompt: Boolean = true,
    /**
     * Every workout with a route records in the GPS saving mode (`GpsSaver`): a fix every ten seconds, no route kept.
     * A ski sport does so whatever this says. On the watch only.
     */
    val gpsSaver: Boolean = false,
    /**
     * The sleep minutes read the wrist's movement from the vendor's own collector where the watch has one
     * and the wearer chose that vendor's platform for the heart rate or the HRV (`RecorderPlan`): no reading
     * is lost while the processor sleeps, and a sleep hold needs no lasting wake lock.
     */
    val platformMotion: Boolean = true,
    /**
     * The daily goals the rings, the steps complication and the quick log tile are drawn against,
     * set on the phone; health-calculations' defaults until it does. Null for no step or energy goal.
     */
    val stepGoal: Int? = DEFAULT_STEP_GOAL,
    val activeKcalGoal: Int? = DEFAULT_ACTIVE_KCAL_GOAL,
    val waterGoalMl: Int = DEFAULT_WATER_GOAL_ML,
) {
    /**
     * The body profile the phone sent, as health-calculations reads it: what a workout's
     * energy, training load and recovery rest on ([tech.mmarca.openwatch.wearlink.WorkoutMetrics]).
     * The zones' heart rates are not in it: they are the zones' own ([zoneBasis]).
     */
    fun bodyProfile(): BodyProfile = BodyProfile(
        birthYear = birthYear,
        weightKg = weightHectograms?.let { it / HECTOGRAMS_PER_KG },
        heightCm = heightCm?.toDouble(),
        sex = sex,
    )

    /**
     * What the heart rate zones rest on: the phone's maximum and resting rate;
     * null until the phone sends a maximum, and then no screen draws or counts
     * zones rather than zones on a guess. Every screen that does takes it from
     * here, so they agree, and follow a figure the phone sends.
     */
    fun zoneBasis(): HeartRateZones.Basis? = maxHeartRate?.let { HeartRateZones.Basis(it, restingHeartRate) }

    companion object {
        private const val HECTOGRAMS_PER_KG = 10.0

        /** The daily goals until the phone sets others: health-calculations' defaults, as the phone app's own first goals. */
        val DEFAULT_STEP_GOAL: Int = MetricDailyGoalKey.STEPS.defaultValue.toInt()
        val DEFAULT_ACTIVE_KCAL_GOAL: Int = MetricDailyGoalKey.ACTIVE_CALORIES_KCAL.defaultValue.toInt()

        /** Two litres, a common goal for a day. */
        const val DEFAULT_WATER_GOAL_ML: Int = 2_000
    }
}

/**
 * What the watch can offer, which the phone reads but cannot change.
 */
data class WatchAbilities(
    /**
     * The sources a wearer could choose now beside the sensor, for the heart rate or the HRV: one
     * behind a grant of its own, which only the watch can ask for, counts once the grant is in.
     */
    val offered: Set<MeasurementSource> = emptySet(),
    /** Whether the watch has a source of the night's skin temperature, and of its SpO2. */
    val skin: Boolean = false,
    val spo2: Boolean = false,
    /** The skin temperature's source is a sensor of the watch itself, not a vendor's platform. */
    val skinSensor: Boolean = false,
    /** The skin temperature's source can record all day on the wrist, not only asleep. */
    val skinAllDay: Boolean = false,
    val skinGranted: Boolean = false,
    val spo2Granted: Boolean = false,
)

/**
 * The watch's settings as the `GET_PREF` and `SET_PREF` tokens
 * ([Preferences]): the phone's settings screen for the watch. Pure.
 */
object WearPreferenceCodec {

    fun encode(preferences: WatchPreferences, abilities: WatchAbilities): Map<String, String> = linkedMapOf(
        Preferences.HEART_RATE_DAY to preferences.heartRateDay.wire,
        Preferences.HEART_RATE_SOURCE to source(preferences.heartRateSource),
        Preferences.HRV_SOURCE to source(preferences.hrvSource),
        Preferences.SLEEP_HOLD to if (preferences.syncedSleepHold) Preferences.SYNCED else Preferences.LOCK,
        Preferences.SKIN_TEMPERATURE to flag(preferences.skinTemperature),
        Preferences.SKIN_ALL_DAY to flag(preferences.skinAllDay),
        Preferences.SPO2 to flag(preferences.spo2AtNight),
        Preferences.HEART_RATE_MAX to (preferences.maxHeartRate ?: 0).toString(),
        Preferences.HEART_RATE_REST to (preferences.restingHeartRate ?: 0).toString(),
        Preferences.BODY_WEIGHT to (preferences.weightHectograms ?: 0).toString(),
        Preferences.BODY_HEIGHT to (preferences.heightCm ?: 0).toString(),
        Preferences.BIRTH_YEAR to (preferences.birthYear ?: 0).toString(),
        Preferences.SEX to sex(preferences.sex),
        Preferences.GOAL_STEPS to (preferences.stepGoal ?: 0).toString(),
        Preferences.GOAL_ACTIVE_KCAL to (preferences.activeKcalGoal ?: 0).toString(),
        Preferences.GOAL_WATER_ML to preferences.waterGoalMl.toString(),
        Preferences.AUTO_PAUSE to flag(preferences.autoPause),
        Preferences.AUTO_DETECT to flag(preferences.autoDetect),
        Preferences.NIGHT_HRV to flag(preferences.nightHrv),
        Preferences.PULSE_WAVE_LOG to flag(preferences.pulseWaveLog),
        Preferences.DAYTIME_HRV to flag(preferences.daytimeHrv),
        Preferences.AUTO_START to flag(preferences.autoStartWorkout),
        Preferences.RUNNING_DYNAMICS to flag(preferences.runningDynamics),
        Preferences.POOL_LENGTH to preferences.poolLengthMetres.toString(),
        Preferences.RECORD_MOTION to flag(preferences.recordMotion),
        Preferences.SWEAT_LOSS to flag(preferences.sweatLoss),
        Preferences.PLATFORM_MOTION to flag(preferences.platformMotion),
        Preferences.UNIT_SYSTEM to if (preferences.unitSystem == UnitSystem.IMPERIAL) Preferences.IMPERIAL else Preferences.METRIC,
        Preferences.SAMSUNG_AVAILABLE to flag(MeasurementSource.SAMSUNG_PLATFORM in abilities.offered),
        Preferences.SKIN_SENSOR to flag(abilities.skinSensor),
        Preferences.SKIN_GRANTED to flag(abilities.skinGranted),
        Preferences.SPO2_GRANTED to flag(abilities.spo2Granted),
        Preferences.MOVE_REMINDER to flag(preferences.moveReminder),
        Preferences.MOVE_START_HOUR to preferences.moveHours.startHour.toString(),
        Preferences.MOVE_END_HOUR to preferences.moveHours.endHour.toString(),
    ) + DayOfWeek.entries.associate { Preferences.moveDay(it.value) to flag(it in preferences.moveHours.days) }

    /**
     * [preferences] with [key] set to [value], or null for a key the phone may
     * not change or a value it does not take. A source the watch does not
     * offer is refused.
     */
    fun apply(preferences: WatchPreferences, abilities: WatchAbilities, key: String, value: String): WatchPreferences? = when (key) {
        Preferences.HEART_RATE_DAY -> HeartRateInterval.fromWire(value)
            ?.takeIf { it == HeartRateInterval.EVERY_10_SECONDS || it == HeartRateInterval.POWER_SAVE }
            ?.let { preferences.copy(heartRateDay = it) }
        Preferences.HEART_RATE_SOURCE -> source(value, abilities)
            ?.takeIf { it != MeasurementSource.SAMSUNG_PPG }?.let { preferences.copy(heartRateSource = it) }
        Preferences.HRV_SOURCE -> source(value, abilities)?.let { preferences.copy(hrvSource = it) }
        Preferences.SLEEP_HOLD -> when (value) {
            Preferences.LOCK -> preferences.copy(syncedSleepHold = false)
            Preferences.SYNCED -> preferences.copy(syncedSleepHold = true)
            else -> null
        }
        Preferences.SKIN_TEMPERATURE -> flag(value)?.takeIf { !it || abilities.skin }?.let { preferences.copy(skinTemperature = it) }
        Preferences.SKIN_ALL_DAY -> flag(value)?.takeIf { !it || abilities.skinAllDay }?.let { preferences.copy(skinAllDay = it) }
        Preferences.SPO2 -> flag(value)?.takeIf { !it || abilities.spo2 }?.let { preferences.copy(spo2AtNight = it) }
        Preferences.HEART_RATE_MAX -> bpm(value, MAX_HEART_RATE_RANGE)?.let { preferences.copy(maxHeartRate = it.takeIf { bpm -> bpm > 0 }) }
        Preferences.HEART_RATE_REST -> bpm(value, RESTING_HEART_RATE_RANGE)?.let { preferences.copy(restingHeartRate = it.takeIf { bpm -> bpm > 0 }) }
        Preferences.BODY_WEIGHT -> whole(value, WEIGHT_HECTOGRAM_RANGE)?.let { preferences.copy(weightHectograms = it.takeIf { hg -> hg > 0 }) }
        Preferences.BODY_HEIGHT -> whole(value, HEIGHT_CM_RANGE)?.let { preferences.copy(heightCm = it.takeIf { cm -> cm > 0 }) }
        Preferences.BIRTH_YEAR -> whole(value, BIRTH_YEAR_RANGE)?.let { preferences.copy(birthYear = it.takeIf { year -> year > 0 }) }
        Preferences.GOAL_STEPS -> whole(value, Preferences.STEP_GOAL_RANGE)?.let { preferences.copy(stepGoal = it.takeIf { goal -> goal > 0 }) }
        Preferences.GOAL_ACTIVE_KCAL -> whole(value, Preferences.ACTIVE_KCAL_GOAL_RANGE)?.let { preferences.copy(activeKcalGoal = it.takeIf { goal -> goal > 0 }) }
        Preferences.GOAL_WATER_ML -> value.toIntOrNull()?.takeIf { it in Preferences.WATER_GOAL_RANGE }?.let { preferences.copy(waterGoalMl = it) }
        Preferences.AUTO_PAUSE -> flag(value)?.let { preferences.copy(autoPause = it) }
        Preferences.AUTO_DETECT -> flag(value)?.let { preferences.copy(autoDetect = it) }
        Preferences.NIGHT_HRV -> flag(value)?.let { preferences.copy(nightHrv = it) }
        Preferences.PULSE_WAVE_LOG -> flag(value)?.let { preferences.copy(pulseWaveLog = it) }
        Preferences.DAYTIME_HRV -> flag(value)?.let { preferences.copy(daytimeHrv = it) }
        Preferences.AUTO_START -> flag(value)?.let { preferences.copy(autoStartWorkout = it) }
        Preferences.RUNNING_DYNAMICS -> flag(value)?.let { preferences.copy(runningDynamics = it) }
        Preferences.POOL_LENGTH -> value.toIntOrNull()?.takeIf { it in Preferences.POOL_LENGTHS }?.let { preferences.copy(poolLengthMetres = it) }
        Preferences.RECORD_MOTION -> flag(value)?.let { preferences.copy(recordMotion = it) }
        Preferences.SWEAT_LOSS -> flag(value)?.let { preferences.copy(sweatLoss = it) }
        Preferences.PLATFORM_MOTION -> flag(value)?.let { preferences.copy(platformMotion = it) }
        Preferences.UNIT_SYSTEM -> when (value) {
            Preferences.METRIC -> preferences.copy(unitSystem = UnitSystem.METRIC)
            Preferences.IMPERIAL -> preferences.copy(unitSystem = UnitSystem.IMPERIAL)
            else -> null
        }
        Preferences.SEX -> when (value) {
            Preferences.FEMALE -> preferences.copy(sex = BiologicalSex.FEMALE)
            Preferences.MALE -> preferences.copy(sex = BiologicalSex.MALE)
            Preferences.OFF -> preferences.copy(sex = null)
            else -> null
        }
        Preferences.MOVE_REMINDER -> flag(value)?.let { preferences.copy(moveReminder = it) }
        Preferences.MOVE_START_HOUR -> value.toIntOrNull()?.takeIf { it in 0 until preferences.moveHours.endHour }
            ?.let { preferences.copy(moveHours = preferences.moveHours.copy(startHour = it)) }
        Preferences.MOVE_END_HOUR -> value.toIntOrNull()?.takeIf { it in preferences.moveHours.startHour + 1..24 }
            ?.let { preferences.copy(moveHours = preferences.moveHours.copy(endHour = it)) }
        else -> moveDay(preferences, key, value)
    }

    /** [preferences] with the weekday of [key] switched as [value] says, or null when [key] is no weekday. */
    private fun moveDay(preferences: WatchPreferences, key: String, value: String): WatchPreferences? {
        val day = DayOfWeek.entries.firstOrNull { Preferences.moveDay(it.value) == key } ?: return null
        val on = flag(value) ?: return null
        val days = if (on) preferences.moveHours.days + day else preferences.moveHours.days - day
        return preferences.copy(moveHours = preferences.moveHours.copy(days = days))
    }

    private val MAX_HEART_RATE_RANGE = 100..230
    private val RESTING_HEART_RATE_RANGE = 25..120

    /** 20 to 400 kg, in 100 g. */
    private val WEIGHT_HECTOGRAM_RANGE = 200..4000
    private val HEIGHT_CM_RANGE = 80..260
    private val BIRTH_YEAR_RANGE = 1900..2100

    /** A whole bpm within [range], or `0` for none; null for anything else. */
    private fun bpm(value: String, range: IntRange): Int? = whole(value, range)

    /** A whole number within [range], or `0` for none; null for anything else. */
    private fun whole(value: String, range: IntRange): Int? = value.toIntOrNull()?.takeIf { it == 0 || it in range }

    private fun sex(sex: BiologicalSex?): String = when (sex) {
        BiologicalSex.FEMALE -> Preferences.FEMALE
        BiologicalSex.MALE -> Preferences.MALE
        null -> Preferences.OFF
    }

    /** [source] as its `hr_source` and `hrv_source` token. */
    fun source(source: MeasurementSource): String = when (source) {
        MeasurementSource.RAW_SENSOR -> Preferences.SENSOR
        MeasurementSource.SAMSUNG_PLATFORM -> Preferences.SAMSUNG
        MeasurementSource.SAMSUNG_PPG -> Preferences.SAMSUNG_PPG
    }

    private fun source(value: String, abilities: WatchAbilities): MeasurementSource? = when (value) {
        Preferences.SENSOR -> MeasurementSource.RAW_SENSOR
        Preferences.SAMSUNG -> MeasurementSource.SAMSUNG_PLATFORM.takeIf { it in abilities.offered }
        // Offered only once its grant is in, which only the watch can ask for.
        Preferences.SAMSUNG_PPG -> MeasurementSource.SAMSUNG_PPG.takeIf { it in abilities.offered }
        else -> null
    }

    private fun flag(on: Boolean): String = if (on) Preferences.ON else Preferences.OFF

    private fun flag(value: String): Boolean? = when (value) {
        Preferences.ON -> true
        Preferences.OFF -> false
        else -> null
    }
}
