package tech.mmarca.openwatch.wear

import tech.mmarca.openwatch.wearlink.HeartRateInterval

/**
 * Which recorders run, and how, from the wearer's settings, the grants, the
 * sensors the watch has and the state of the wrist and the night. Pure, so
 * the service's policy is tested like [HeartRateSchedule]: [WearAppService]
 * gathers the [Inputs], [decide]s, and hands the [Plan] to every [Recorder]
 * in [WearGraph.recorders].
 *
 * App heuristic: a power and permission policy, no published source; it makes no measurement claim.
 */
object RecorderPlan {

    data class Inputs(
        val heartRateGranted: Boolean,
        val stepsGranted: Boolean,
        val skinTemperatureGranted: Boolean,
        val oxygenSaturationGranted: Boolean,
        val settings: WatchPreferences,
        val hasStepCounter: Boolean,
        val hasAccelerometer: Boolean,
        val hasBarometer: Boolean,
        /** The watch's vendor collects the wrist's movement itself (`VendorSources.motion`). */
        val hasPlatformMotion: Boolean = false,
        /** False while [WornMonitor] says the watch is off the wrist. */
        val worn: Boolean,
        /** Bedtime mode, as [BedtimeMonitor] reads it. */
        val bedtime: Boolean,
        /** The sleep recorder holds sleep ([SleepMinuteRecorder.isSleepHolding]), from bedtime mode or [SleepHold]. */
        val sleepHolding: Boolean,
        val workout: Boolean,
        /**
         * The two minutes of a heart rate recovery after a workout's stop: the heart rate
         * stays as it was during the workout, live, so each of the recovery's marks has a
         * reading within its seconds.
         */
        val recovering: Boolean = false,
        /**
         * The watch app is on screen ([WearGraph.setInteractive], from `MainActivity`): the
         * step counter hands its steps over at once, so the screens follow them as they come.
         */
        val interactive: Boolean = false,
        /** The skin source can run all day on the wrist, not only in a sleep hold (`SkinSource.allDay`); the wearer chooses ([WatchPreferences.skinAllDay]). */
        val skinAllDay: Boolean = false,
    )

    data class Plan(
        /** The interval in force, [HeartRateInterval.OFF] for none. */
        val heartRate: HeartRateInterval,
        /** The source asked for; the recorder falls back to the sensor when the platform fails. */
        val heartRateSource: MeasurementSource,
        /**
         * The heart rate as it happens: the sensor unbatched, every reading kept, one a second.
         * During a workout, whose zones, live value and figures read the whole curve; the
         * day's batches hand it over up to 40 seconds late, the Samsung platform's minutes
         * late with the screen off.
         */
        val heartRateLive: Boolean,
        val steps: Boolean,
        /**
         * The steps as they happen: the counter unbatched while the app is on screen, so the
         * dashboard follows each one. Not in a workout or its recovery: the workout counts its
         * own steps, and the screen shows the workout, not the day's.
         */
        val stepsLive: Boolean = false,
        val sleepMinutes: Boolean,
        /**
         * The sleep minutes read the vendor's collector instead of the accelerometer: where the watch has one,
         * the setting is on and the wearer chose the vendor's platform for the heart rate or the HRV, so a
         * watch whose wearer never opted in to the platform never asks it.
         */
        val platformMotion: Boolean = false,
        val ascent: Boolean,
        /** The night HRV windows may run; each window still waits for a still arm in a sleep hold. */
        val nightHrv: Boolean,
        /** The pulse-wave log may run; each window still waits for a still arm in the day. */
        val pulseWave: Boolean = false,
        /** The daytime HRV windows may run; each still waits for a still wrist, outside a workout and the charger. */
        val daytimeHrv: Boolean = false,
        val skinTemperature: Boolean,
        /** Skin temperature records all day on the wrist, not only in a sleep hold: the source can, and the wearer switched it on. */
        val skinAllDay: Boolean = false,
        /** SpO2 spot measurements may run; each one still waits for a sleep hold. */
        val spo2: Boolean,
    )

    fun decide(inputs: Inputs): Plan {
        val granted = inputs.heartRateGranted
        val settings = inputs.settings
        val active = inputs.workout || inputs.recovering
        // The sensor rests off the wrist, except for a workout and its recovery, which record at the full rate.
        val heartRate = if (granted && (inputs.worn || active)) {
            HeartRateSchedule.interval(
                heartRate = true,
                sleepRecording = true,
                // The sleep minutes read every sample while sleep is held.
                bedtime = inputs.bedtime || inputs.sleepHolding,
                day = settings.heartRateDay,
                night = settings.heartRateDay,
                workout = active,
            )
        } else {
            HeartRateInterval.OFF
        }
        // Skin temperature while sleep is held on the wrist; all day, where the source can and the wearer chose it, whenever it is worn.
        val night = granted && inputs.worn && inputs.sleepHolding
        val skin = settings.skinTemperature && inputs.skinTemperatureGranted
        val skinAllDay = skin && inputs.skinAllDay && settings.skinAllDay
        val live = heartRate != HeartRateInterval.OFF && active
        val steps = inputs.stepsGranted && inputs.hasStepCounter
        val plan = Plan(
            heartRate = heartRate,
            // A workout and its recovery read the sensor, whatever the source setting: only the sensor can be read live.
            heartRateSource = if (live) MeasurementSource.RAW_SENSOR else settings.heartRateSource,
            heartRateLive = live,
            steps = steps,
            stepsLive = steps && inputs.interactive && !active,
            // The accelerometer and the barometer are open to every app.
            sleepMinutes = inputs.hasAccelerometer,
            platformMotion = inputs.hasAccelerometer && inputs.hasPlatformMotion && inputs.stepsGranted && settings.platformMotion &&
                (settings.heartRateSource != MeasurementSource.RAW_SENSOR || settings.hrvSource != MeasurementSource.RAW_SENSOR),
            ascent = inputs.hasBarometer,
            // The raw PPG sits under the heart rate grant.
            nightHrv = granted && settings.nightHrv,
            pulseWave = granted && settings.pulseWaveLog && inputs.worn && !active && !inputs.sleepHolding,
            // Only on the wrist, and not in a workout, whose recorder holds the heart rate sensor.
            daytimeHrv = granted && settings.daytimeHrv && inputs.worn && !active,
            skinTemperature = skin && (night || (skinAllDay && inputs.worn)),
            skinAllDay = skinAllDay,
            spo2 = granted && settings.spo2AtNight && inputs.oxygenSaturationGranted,
        )
        if (inputs.worn || active) return plan
        // Off the wrist only the off-body sensor listens. The vendor's platform stays bound while any of its trackers
        // runs, and the watch's green light kept blinking until the binding went. The step counter stays: the
        // hardware counts anyway, and unsubscribing would lose the steps not yet handed over.
        return plan.copy(sleepMinutes = false, platformMotion = false, ascent = false, nightHrv = false, spo2 = false)
    }
}

/**
 * A recorder the service runs: it follows the [RecorderPlan.Plan] in force
 * and stops with the service. [WearGraph] builds each once per process; the
 * service starts, changes and stops them through this interface alone.
 */
interface Recorder {
    val isRunning: Boolean

    /** Starts, changes or stops what this recorder runs to match [plan]. Main thread. */
    fun apply(plan: RecorderPlan.Plan)

    fun stop()
}
