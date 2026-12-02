package tech.mmarca.openwatch.wear

/**
 * How the batched recorders register on this watch: the one report latency
 * they share, so their batches arrive in one wake-up, and the variant of its
 * sensor each takes. Decided once from the watch's own sensor list
 * ([decide]); the recorders hold no latency and choose no variant themselves -
 * [SleepMinuteRecorder] is the one exception, varying the accelerometer's
 * *rate* (never the latency) by its own hold state, the way [StepRecorder]
 * already varies its own registration by its live/heart-rate state.
 *
 * There is one profile so far, [HUB_40S], tuned on the Galaxy Watch7 and
 * Watch8 sensor hub: the heart rate is the sensor that wakes the processor,
 * and its 40 seconds must fit inside the accelerometer's buffer, which
 * cannot wake the watch and holds 300 readings, 48 seconds at the 6.25 Hz
 * that hub delivers; at a minute the first night kept 30 readings a minute.
 * A second profile needs a watch to tune it on.
 */
data class BatchingProfile(
    /** The profile's name in the device report. */
    val name: String,
    /** How long the sensor hub may hold readings before it hands them over, microseconds. */
    val reportLatencyMicros: Int,
    /** The heart rate: the waking variant where the watch has one, so its batch wakes the watch; else the other. */
    val heartRate: SensorFacts?,
    /** The accelerometer and the barometer: the variants that do not wake the watch. */
    val accelerometer: SensorFacts?,
    val barometer: SensorFacts?,
    /** The step counter that counts while the processor sleeps and reports with the heart rate's batches. */
    val stepCounter: SensorFacts?,
    /** The step counter that wakes the watch itself, taken while the heart rate's batches do not; null without one. */
    val stepCounterWaking: SensorFacts?,
) {
    companion object {
        const val HUB_40S = "hub-40s"

        /** [HUB_40S]'s latency. `MinuteAggregator`'s close lag and `SensorTime`'s stale age count on a batch no later than this. */
        const val HUB_40S_LATENCY_MICROS = 40 * 1_000_000

        /** Five readings a second: enough to count a turn in bed, a fraction of the hub's budget. The sleep minutes' specification rests on it. */
        const val ACCELEROMETER_SAMPLING_MICROS = 200_000

        /**
         * One reading a second, while [SleepMinuteRecorder] sees no hold: at
         * this rate the 300-reading buffer covers 300 seconds instead of 48,
         * so a longer gap between wake-ups survives it. Whether the hub
         * honors a rate this slow, rather than its own floor of 6.25 Hz (the
         * speed `sleep-minute-features.md` calls "the slowest it runs"), is
         * not yet checked on a real watch. Should it honor it, an idle minute
         * is not the same minute: about 60 readings, so every one is flagged
         * `SPARSE`, and the movement count is scaled by 300/60 and taken
         * between readings a second apart, which [SleepHold]'s thresholds
         * were not tuned on.
         */
        const val ACCELEROMETER_IDLE_SAMPLING_MICROS = 1_000_000

        fun decide(hardware: WatchHardware): BatchingProfile = BatchingProfile(
            name = HUB_40S,
            reportLatencyMicros = HUB_40S_LATENCY_MICROS,
            heartRate = hardware.heartRate.let { it.wakeUp ?: it.nonWakeUp },
            accelerometer = hardware.accelerometer.nonWakeUp,
            barometer = hardware.barometer.nonWakeUp,
            stepCounter = hardware.stepCounter.nonWakeUp,
            stepCounterWaking = hardware.stepCounter.wakeUp,
        )
    }
}
