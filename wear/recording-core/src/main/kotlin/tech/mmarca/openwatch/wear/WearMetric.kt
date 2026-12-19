package tech.mmarca.openwatch.wear

import tech.mmarca.openwatch.wearlink.WearLinkAlarmSample
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSamples
import tech.mmarca.openwatch.wearlink.WearLinkDynamics
import tech.mmarca.openwatch.wearlink.WearLinkEcg
import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording
import tech.mmarca.openwatch.wearlink.WearLinkEntries
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WearLinkPulseWaves
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutLines

/**
 * One series the watch records for the phone, and everything [MetricStore]
 * needs to keep it: a stable key, how a value becomes the row's text and
 * back, its time, what a second value at the same time does, and how long
 * rows stay.
 *
 * The row text is the value's line in the `:wearlink` protocol, so the
 * format is defined and tested once, in that module, and what the store
 * holds is exactly what the phone receives. A new metric is one more
 * definition in [WearMetrics] plus its line in `:wearlink`; the store, its
 * pruning and its tests do not change.
 */
class WearMetric<T>(
    /** The table key. Never reused or renamed: it is how the rows are found. */
    val key: String,
    val encode: (T) -> String,
    /** Null for a row this build cannot read; such a row is skipped, never fatal. */
    val decode: (String) -> T?,
    val timeOf: (T) -> Long,
    val onSameTime: OnSameTime,
    val retentionMillis: Long = WEEK_MILLIS,
) {
    /** What a value does when the store already holds one at its time. */
    enum class OnSameTime {
        /** The first value stays: a sample is final once taken. */
        KEEP,

        /** The new value replaces it: a row that is rewritten as its period fills in. */
        REPLACE,
    }

    override fun toString(): String = "WearMetric($key)"

    companion object {
        /** A week: long enough to miss a few days of syncing, small enough to stay bounded. */
        const val WEEK_MILLIS: Long = 7L * 24 * 60 * 60 * 1000

        /** Four weeks: what the pulse-wave log keeps, long enough to pair with the cuff readings of a month. */
        const val FOUR_WEEKS_MILLIS: Long = 28L * 24 * 60 * 60 * 1000

        /** A month: what a workout or an entry made by hand is worth keeping, longer than a week of minutes. */
        const val MONTH_MILLIS: Long = 30L * 24 * 60 * 60 * 1000
    }
}

/** Every series the watch records. */
object WearMetrics {

    /** One heart rate sample every ten seconds at most; see `HeartRateRecorder`. */
    val HEART_RATE = WearMetric(
        key = WearLinkProtocol.CAP_HEART_RATE,
        encode = { s: WearLinkProtocol.HeartRateSample -> WearLinkProtocol.formatSample(s.epochMillis, s.bpm) },
        decode = WearLinkProtocol::parseSample,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
    )

    /**
     * One row per clock minute, the sleep pipeline's input; see
     * `docs/engineering/sleep-minute-features.md`. A minute is written again
     * while late readings for it arrive, so the newest row wins.
     */
    val SLEEP_MINUTES = WearMetric(
        key = WearLinkProtocol.CAP_SLEEP_MINUTES,
        encode = WearLinkProtocol::formatSleepMinute,
        decode = WearLinkProtocol::parseSleepMinute,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.REPLACE,
    )

    /**
     * Steps per clock minute; see `StepRecorder`. A minute is written again
     * while late steps for it arrive, so the newest row wins.
     */
    val STEPS = WearMetric(
        key = WearLinkProtocol.CAP_STEPS,
        encode = WearLinkProtocol::formatStepMinute,
        decode = WearLinkProtocol::parseStepMinute,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.REPLACE,
    )

    /**
     * Height climbed per clock minute, in decimetres; see `AscentRecorder`. A
     * minute is written again while late readings arrive, so the newest row
     * wins. Rows of builds that sent whole floors (`fl`) are under another
     * key and are never read as ascent.
     */
    val ASCENT = WearMetric(
        key = WearLinkProtocol.CAP_ASCENT,
        encode = WearLinkProtocol::formatAscentMinute,
        decode = WearLinkProtocol::parseAscentMinute,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.REPLACE,
    )

    /**
     * One row per night-time HRV window, keyed on its start; see
     * `NightHrvRecorder`. A window is final once measured.
     */
    val HRV = WearMetric(
        key = WearLinkProtocol.CAP_HRV,
        encode = WearLinkProtocol::formatHrvWindow,
        decode = WearLinkProtocol::parseHrvWindow,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
    )

    /**
     * The breathing rate of a night-time window, keyed on its start; see
     * `NightHrvRecorder`. A window is final once measured.
     */
    val RESPIRATORY_RATE = WearMetric(
        key = WearLinkProtocol.CAP_RESPIRATORY_RATE,
        encode = WearLinkProtocol::formatRespiratoryWindow,
        decode = WearLinkProtocol::parseRespiratoryWindow,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
    )

    /**
     * Skin temperature per clock minute, from the Samsung platform or Pixel's
     * raw sensor; see `SkinTemperatureRecorder`. A minute is written again
     * while late points for it arrive, so the newest row wins.
     */
    val SKIN_TEMPERATURE = WearMetric(
        key = WearLinkProtocol.CAP_SKIN_TEMPERATURE,
        encode = WearLinkProtocol::formatSkinMinute,
        decode = WearLinkProtocol::parseSkinMinute,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.REPLACE,
    )

    /**
     * Skin temperature per clock minute outside a sleep hold, from a source that runs
     * all day (`SkinSource.allDay`; the Pixel Watch's sensor today). Watch only: not in [SERIES] or [ALL], so the link never announces or
     * serves it and no daytime minute becomes a "night" in Health Connect.
     */
    val SKIN_TEMPERATURE_DAY = WearMetric(
        key = "skd",
        encode = WearLinkProtocol::formatSkinMinute,
        decode = WearLinkProtocol::parseSkinMinute,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.REPLACE,
        // A week, as PRIVACY.md promises and the "Skin temp now" card charts it: its seven bars,
        // today and the six days before, all start within the last seven days.
        retentionMillis = WearMetric.WEEK_MILLIS,
    )

    /** One SpO2 spot measurement at night from the Samsung platform; see `Spo2Recorder`. Final once taken. */
    val SPO2 = WearMetric(
        key = WearLinkProtocol.CAP_SPO2,
        encode = WearLinkProtocol::formatSpo2,
        decode = WearLinkProtocol::parseSpo2,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
    )

    /** One header per finished workout, keyed on its start; see `WorkoutRecorder`. */
    val WORKOUTS = WearMetric(
        key = WearLinkProtocol.CAP_WORKOUTS,
        encode = WearLinkWorkoutLines::formatHeader,
        decode = WearLinkWorkoutLines::parseHeader,
        timeOf = { it.startMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.MONTH_MILLIS,
    )

    /** The pauses of the workouts, keyed on a pause's start. */
    val WORKOUT_PAUSES = WearMetric(
        key = "wp",
        encode = WearLinkWorkoutLines::formatPause,
        decode = WearLinkWorkoutLines::parsePause,
        timeOf = { it.startMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.MONTH_MILLIS,
    )

    /** What the sport analysis found in the workouts (a swim's lengths, a machine's minutes), keyed on a segment's start; an analysis run again writes over them. */
    val WORKOUT_SEGMENTS = WearMetric(
        key = "wl",
        encode = WearLinkWorkoutLines::formatSegment,
        decode = WearLinkWorkoutLines::parseSegment,
        timeOf = { it.startMillis },
        onSameTime = WearMetric.OnSameTime.REPLACE,
        retentionMillis = WearMetric.MONTH_MILLIS,
    )

    /** The GPS fixes of the workouts, keyed on a fix's time. Stored as they arrive, so a killed app keeps its route. */
    val WORKOUT_POINTS = WearMetric(
        key = "wr",
        encode = WearLinkWorkoutLines::formatPoint,
        decode = WearLinkWorkoutLines::parsePoint,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.MONTH_MILLIS,
    )

    /**
     * The entries made on the watch, by hand (the quick log) or by a spot
     * measurement, keyed on their time; see `EntryLog`, their one writer, which
     * moves an entry to the next free millisecond, since a second value at the
     * same time would be dropped. Final once made. Kept a month, like a workout.
     */
    val ENTRIES = WearMetric(
        key = WearLinkProtocol.CAP_ENTRIES,
        encode = WearLinkEntries::format,
        decode = WearLinkEntries::parse,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.MONTH_MILLIS,
    )

    /**
     * A run's dynamics, a row a minute, keyed on the minute's start: worked out from the motion
     * sensors once the run ends (`SportAnalysisJob`), so final once written. Kept a month, like a workout.
     */
    val RUN_DYNAMICS = WearMetric(
        key = WearLinkProtocol.CAP_RUN_DYNAMICS,
        encode = WearLinkDynamics::format,
        decode = WearLinkDynamics::parse,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.MONTH_MILLIS,
    )

    /**
     * An ECG recorded on the watch, a row each, keyed on its first sample; its trace is [ECG_TRACE].
     * Final once written. Kept a month, like a workout.
     */
    val ECG = WearMetric<WearLinkEcgRecording>(
        key = WearLinkProtocol.CAP_ECG,
        encode = WearLinkEcg::format,
        decode = WearLinkEcg::parseRecording,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.MONTH_MILLIS,
    )

    /** An ECG's trace, a row a quarter of a second, keyed on the chunk's first sample; written before its [ECG] row. */
    val ECG_TRACE = WearMetric<WearLinkEcgChunk>(
        key = WearLinkProtocol.CAP_ECG_TRACE,
        encode = WearLinkEcg::format,
        decode = WearLinkEcg::parseChunk,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.MONTH_MILLIS,
    )

    /**
     * One row per pulse-wave window of the daytime log, keyed on its start; see `PulseWaveRecorder`.
     * Final once measured. Kept four weeks, which is what a comparison with cuff readings needs.
     */
    val PULSE_WAVE = WearMetric(
        key = WearLinkProtocol.CAP_PULSE_WAVE,
        encode = WearLinkPulseWaves::format,
        decode = WearLinkPulseWaves::parse,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.FOUR_WEEKS_MILLIS,
    )

    /**
     * What the watch's alarm clock showed when it looked, one row per look, keyed on the time of the look; see
     * `WatchAlarmSampler`. Final once taken. A week, so a phone away for days still gets the nights.
     */
    val ALARM_SAMPLES = WearMetric(
        key = WearLinkProtocol.CAP_ALARM_SAMPLES,
        encode = WearLinkAlarmSamples::format,
        decode = WearLinkAlarmSamples::parse,
        timeOf = { it.sampledAtMillis },
        onSameTime = WearMetric.OnSameTime.KEEP,
        retentionMillis = WearMetric.WEEK_MILLIS,
    )

    /**
     * The series whose row is one value and one whole protocol line: what the link serves to
     * `SINCE` by key, straight from the store. A workout is a header with its pauses and route
     * under three keys, so it keeps its own request.
     */
    val SERIES: List<WearMetric<*>> = listOf(
        HEART_RATE, SLEEP_MINUTES, STEPS, ASCENT, HRV, RESPIRATORY_RATE, SKIN_TEMPERATURE, SPO2, ENTRIES, RUN_DYNAMICS, PULSE_WAVE,
        ECG_TRACE, ECG, ALARM_SAMPLES,
    )

    /**
     * The wrist's movement per minute, for the activity detection; on the watch only, never announced
     * nor sent (not in [ALL]). A day is enough: the detection looks back three hours.
     */
    val MOVEMENT = WearMetric(
        key = "mv",
        encode = MovementMinute::format,
        decode = MovementMinute::parse,
        timeOf = { it.epochMillis },
        onSameTime = WearMetric.OnSameTime.REPLACE,
        retentionMillis = 24 * 60 * 60_000L,
    )

    val ALL: List<WearMetric<*>> = SERIES + listOf(WORKOUTS, WORKOUT_PAUSES, WORKOUT_POINTS, WORKOUT_SEGMENTS)
}
