package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.Record
import java.time.Instant
import java.time.ZoneId
import tech.mmarca.healthcalculations.model.WearSleepMinute
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.wearlink.SleepMinuteMapping
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSample
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSamples
import tech.mmarca.openwatch.wearlink.WearLinkDynamics
import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute
import tech.mmarca.openwatch.wearlink.WearLinkEcg
import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording
import tech.mmarca.openwatch.wearlink.WearLinkEntries
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave
import tech.mmarca.openwatch.wearlink.WearLinkPulseWaves
import tech.mmarca.openwatch.wearlink.WearLinkSince

/**
 * One series the watch keeps one line per value, as the phone pulls it with `SINCE`: the key the
 * watch stores and announces it under, how one of its lines reads, and the time of a value. A
 * series whose values are written one record each also says how ([writes]); the others have a
 * pass of their own in the sync, because a record there is an estimate over many values.
 * [lineBytes] is about what one line takes on the link, which sizes a `SINCE` page ([pageLines]).
 */
class WearSeries<T : Any>(
    val key: String,
    val parse: (String) -> T?,
    val timeOf: (T) -> Instant,
    val writes: Writes<T>? = null,
    val lineBytes: Int = DEFAULT_LINE_BYTES,
) {
    /** Lines to ask per page: [PAGE_BYTES] over [lineBytes], within what the protocol serves. */
    val pageLines: Int get() = (PAGE_BYTES / lineBytes).coerceIn(1, WearLinkSince.MAX_LIMIT)

    /** One Health Connect record per value: the grant it needs, and the record, or null for a value Health Connect would refuse. */
    class Writes<T>(
        val label: String,
        val healthSeries: HealthSeries,
        val permission: String,
        val record: (T, ZoneId, salt: String) -> Record?,
    )

    override fun toString(): String = "WearSeries($key)"

    companion object {
        /**
         * What one page may carry. The watch's Bluetooth link was measured at 9 KB/s and a page
         * waits as long as the other requests wait for the link (30 s at most), so a page of
         * 40 KB takes under 5 s; a link that breaks part way loses that much and no more, because
         * the sync stores its cursor after every page (a series that [newerThan] pulls whole
         * moves it only after the whole pull).
         */
        const val PAGE_BYTES = 40_000

        /** A sleep minute, the longest line; the others say theirs. */
        const val DEFAULT_LINE_BYTES = 100
    }
}

/** Every series the phone pulls from the watch, by the watch's key. */
object WearOsSeries {

    val HEART_RATE = WearSeries(
        key = WearLinkProtocol.CAP_HEART_RATE,
        parse = { line -> WearLinkProtocol.parseSample(line)?.let { WearOsHeartRateSample(Instant.ofEpochMilli(it.epochMillis), it.bpm) } },
        timeOf = { it.time },
        lineBytes = 20,
    )

    val SLEEP_MINUTES = WearSeries<WearSleepMinute>(
        key = WearLinkProtocol.CAP_SLEEP_MINUTES,
        parse = { line -> WearLinkProtocol.parseSleepMinute(line)?.let(SleepMinuteMapping::toDomain) },
        timeOf = { it.time },
    )

    val STEPS = WearSeries(
        key = WearLinkProtocol.CAP_STEPS,
        parse = { line -> WearLinkProtocol.parseStepMinute(line)?.let { WearOsStepMinute(Instant.ofEpochMilli(it.epochMillis), it.steps) } },
        timeOf = { it.start },
        lineBytes = 20,
    )

    val ASCENT = WearSeries(
        key = WearLinkProtocol.CAP_ASCENT,
        parse = { line -> WearLinkProtocol.parseAscentMinute(line)?.let { WearOsAscentMinute(Instant.ofEpochMilli(it.epochMillis), it.decimetres / 10.0) } },
        timeOf = { it.start },
        lineBytes = 20,
    )

    val SKIN_TEMPERATURE = WearSeries(
        key = WearLinkProtocol.CAP_SKIN_TEMPERATURE,
        parse = { line -> WearLinkProtocol.parseSkinMinute(line)?.let { WearOsSkinMinute(Instant.ofEpochMilli(it.epochMillis), it.skinCelsius) } },
        timeOf = { it.time },
        lineBytes = 20,
    )

    val HRV = WearSeries(
        key = WearLinkProtocol.CAP_HRV,
        parse = { line -> WearLinkProtocol.parseHrvWindow(line)?.let { WearOsHrvWindow(Instant.ofEpochMilli(it.epochMillis), it.rmssdMillis, it.beats, it.daytime) } },
        timeOf = { it.start },
        writes = WearSeries.Writes("hrv", HealthSeries.HEART_RATE_VARIABILITY, WearOsHrvImport.writePermission, WearOsHrvImport::record),
        lineBytes = 30,
    )

    val RESPIRATORY_RATE = WearSeries(
        key = WearLinkProtocol.CAP_RESPIRATORY_RATE,
        parse = { line ->
            WearLinkProtocol.parseRespiratoryWindow(line)?.let { WearOsRespiratoryWindow(Instant.ofEpochMilli(it.epochMillis), it.breathsPerMinute, it.routes) }
        },
        timeOf = { it.start },
        writes = WearSeries.Writes("breathing", HealthSeries.RESPIRATORY_RATE, WearOsRespiratoryImport.writePermission, WearOsRespiratoryImport::record),
        lineBytes = 30,
    )

    val SPO2 = WearSeries(
        key = WearLinkProtocol.CAP_SPO2,
        parse = { line -> WearLinkProtocol.parseSpo2(line)?.let { WearOsSpo2Measurement(Instant.ofEpochMilli(it.epochMillis), it.percent) } },
        timeOf = { it.time },
        writes = WearSeries.Writes("spo2", HealthSeries.OXYGEN_SATURATION, WearOsSpo2Import.writePermission, WearOsSpo2Import::record),
        lineBytes = 20,
    )

    /**
     * The entries made on the watch, by hand or by a spot measurement ([WearLinkEntries]): several
     * record types under several grants, so a pass of their own ([WearOsEntrySync]). A type this
     * build does not know does not parse, and is skipped.
     */
    val ENTRIES = WearSeries<WearLinkEntry>(
        key = WearLinkProtocol.CAP_ENTRIES,
        parse = WearLinkEntries::parse,
        timeOf = { Instant.ofEpochMilli(it.epochMillis) },
        lineBytes = 60,
    )

    /**
     * A run's dynamics, a minute each, worked out on the watch from its motion sensors
     * ([WearLinkDynamics]): no Health Connect type holds them, so a pass of their own keeps them
     * in the phone's database ([WearOsKeptSeriesSync]) for OpenLink.
     */
    val RUN_DYNAMICS = WearSeries<WearLinkDynamicsMinute>(
        key = WearLinkProtocol.CAP_RUN_DYNAMICS,
        parse = WearLinkDynamics::parse,
        timeOf = { Instant.ofEpochMilli(it.epochMillis) },
        lineBytes = 80,
    )

    /**
     * An ECG's trace, a line a quarter second ([WearLinkEcg]); kept in the phone's database before its
     * recording ([ECG]), as the watch writes it ([WearOsKeptSeriesSync]).
     */
    val ECG_TRACE = WearSeries<WearLinkEcgChunk>(
        key = WearLinkProtocol.CAP_ECG_TRACE,
        parse = WearLinkEcg::parseChunk,
        timeOf = { Instant.ofEpochMilli(it.epochMillis) },
        lineBytes = 380,
    )

    /** An ECG recorded on the watch: its time, rate, heart rate and rhythm ([WearLinkEcg]). */
    val ECG = WearSeries<WearLinkEcgRecording>(
        key = WearLinkProtocol.CAP_ECG,
        parse = WearLinkEcg::parseRecording,
        timeOf = { Instant.ofEpochMilli(it.epochMillis) },
        lineBytes = 50,
    )

    /**
     * The pulse-wave windows of the watch's opt-in daytime log, a line a window ([WearLinkPulseWaves]); kept
     * in the phone's database ([WearOsKeptSeriesSync]), not in Health Connect, which has no type for them.
     */
    val PULSE_WAVE = WearSeries<WearLinkPulseWave>(
        key = WearLinkProtocol.CAP_PULSE_WAVE,
        parse = WearLinkPulseWaves::parse,
        timeOf = { Instant.ofEpochMilli(it.epochMillis) },
        lineBytes = 80,
    )

    /**
     * What the watch's own alarm clock showed when it looked, a line a look ([WearLinkAlarmSamples]); kept for the
     * phone's sleep inputs ([WearOsKeptSeriesSync]), which merge it with the phone's own samples.
     */
    val ALARM_SAMPLES = WearSeries<WearLinkAlarmSample>(
        key = WearLinkAlarmSamples.CAP,
        parse = WearLinkAlarmSamples::parse,
        timeOf = { Instant.ofEpochMilli(it.sampledAtMillis) },
        lineBytes = 32,
    )

    val ALL: List<WearSeries<*>> =
        listOf(HEART_RATE, SLEEP_MINUTES, STEPS, ASCENT, SKIN_TEMPERATURE, HRV, RESPIRATORY_RATE, SPO2, ENTRIES, RUN_DYNAMICS, PULSE_WAVE, ALARM_SAMPLES, ECG_TRACE, ECG)
}
