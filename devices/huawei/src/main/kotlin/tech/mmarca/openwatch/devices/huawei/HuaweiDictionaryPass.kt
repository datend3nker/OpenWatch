package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.HealthRecordStore
import tech.mmarca.openwatch.data.repository.RecordWrite
import tech.mmarca.openwatch.data.repository.contract.HuaweiWellnessRepository
import tech.mmarca.openwatch.data.repository.insertNewer
import tech.mmarca.openwatch.data.repository.partitionByWriteGrant
import tech.mmarca.openwatch.devices.core.saltedRecordId
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SkipReason
import tech.mmarca.openwatch.devices.core.sync.SkippedSeries
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.HuaweiWellnessMetric
import tech.mmarca.openwatch.domain.model.HuaweiWellnessSample
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * A band's dictionary series, each where the band says it has it: its heart rate variability
 * (RMSSD) and a cuff's blood pressure, which Health Connect holds, and its reading of the
 * wearer's mood, of a night's sleep apnea risk and of the altitude through the day (which it does
 * not hold, so they go to the band's own table: Health Connect keeps an altitude only on a
 * workout's route). Each class is asked for from just after the newest entry taken, or
 * [HuaweiDaySync.FIRST_SYNC] back.
 */
@Singleton
class HuaweiDictionaryPass(
    private val store: HuaweiStore,
    private val records: HealthRecordStore,
    private val healthConnect: HealthConnectReads,
    private val wellness: HuaweiWellnessRepository,
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
) {
    @Inject
    constructor(store: HuaweiStore, records: HealthRecordStore, healthConnect: HealthConnectReads, wellness: HuaweiWellnessRepository) :
        this(store, records, healthConnect, wellness, Instant::now, ZoneId::systemDefault)

    private val log = HuaweiLog

    /** The classes a band with [capabilities] keeps, by the ability bit that says so. */
    fun classes(capabilities: HuaweiCapabilities): List<Int> {
        if (!capabilities.supports(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND)) return emptyList()
        return KNOWN.filter { known -> known.bits.any(capabilities::expands) }.map { it.dictionaryClass }
    }

    /**
     * Which series a band with [capabilities] offers and which it does not, by the bit that
     * says so, as one line for [HuaweiLog]: what a wearer whose band shows no altitude can send.
     */
    fun describe(capabilities: HuaweiCapabilities): String {
        if (!capabilities.supports(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND)) return "series: none, the band has no P2P service"
        return "series: " + KNOWN.joinToString(", ") { known ->
            "${known.name} ${if (known.bits.any(capabilities::expands)) "offered" else "not offered"} (bit ${known.bits.joinToString("/")})"
        }
    }

    /** What was written of the readings taken one at a time, and what was left out for a missing grant. */
    suspend fun sync(device: BleSensorDevice, link: HuaweiLink, classes: List<Int>): HuaweiDayOutcome {
        if (classes.isEmpty()) return HuaweiDayOutcome(emptyMap(), emptySet())
        val dictionary = HuaweiDictionarySync(HuaweiP2P(link))
        if (!dictionary.available()) {
            log.log("the band's file-sync app did not answer")
            return HuaweiDayOutcome(emptyMap(), emptySet())
        }
        log.log("series asked for: ${classes.joinToString(", ") { nameOf(it) }}")
        val written = mutableMapOf<SyncTally, Int>()
        val skipped = mutableSetOf<SkippedSeries>()
        val end = now()
        for (dictionaryClass in classes) {
            if (dictionaryClass == HuaweiDictionarySync.BLOOD_PRESSURE_CLASS && PRESSURE_WRITE !in healthConnect.grantedPermissions()) {
                // Not asked, so its cursor stays: each reading was taken on purpose, and waits on the watch for the grant.
                log.log("${nameOf(dictionaryClass)}: not asked, its grant is missing")
                skipped += SkippedSeries(HealthSeries.RECORDS, SkipReason.PERMISSION, setOf(PRESSURE_WRITE))
                continue
            }
            val from = store.dictionaryCursor(device.id, dictionaryClass)?.plus(1) ?: end.minus(HuaweiDaySync.FIRST_SYNC).toEpochMilli()
            var taken = 0
            // Each batch is kept as it comes, and the next sync goes on after it: a long series survives a link that drops.
            val answered = dictionary.batches(dictionaryClass, from, end.toEpochMilli()) { entries ->
                when (dictionaryClass) {
                    HuaweiDictionarySync.HRV_CLASS -> skipped += writeHrv(device, entries)
                    HuaweiDictionarySync.BLOOD_PRESSURE_CLASS -> {
                        val outcome = writeBloodPressure(device, entries)
                        outcome.written.forEach { (kind, count) -> written.merge(kind, count, Int::plus) }
                        skipped += outcome.skipped
                    }
                    else -> wellness.upsert(device.id, entries.flatMap { samples(dictionaryClass, it) })
                }
                store.putDictionaryCursor(device.id, dictionaryClass, HuaweiDictionarySync.newest(entries))
                taken += entries.size
            }
            log.log("${nameOf(dictionaryClass)}: $taken entr(ies)" + if (answered) "" else ", then no answer")
        }
        return HuaweiDayOutcome(written, skipped)
    }

    private suspend fun writeBloodPressure(device: BleSensorDevice, entries: List<HuaweiDictionaryEntry>): HuaweiDayOutcome {
        val watch = HuaweiDayImport.device(device.bluetoothName, store.bandInfo(device.id)?.name)
        val readings = entries.map { it to HuaweiBloodPressureImport.records(it, zone(), device.idSalt, watch) }
        val unread = readings.filter { it.second.isEmpty() }.map { it.first }
        if (unread.isNotEmpty()) {
            // The numbers its values go by, never a value: enough to tell another layout from a reading out of range.
            val numbers = unread.flatMap { it.numbers.keys }.toSortedSet()
            log.log("blood pressure: ${unread.size} of ${entries.size} left out, their values numbered ${numbers.joinToString(", ")}")
        }
        val (allowed, withheld) = partitionByWriteGrant(readings.flatMap { it.second }, healthConnect.grantedPermissions())
        val writes = records.insertNewer(allowed)
        return HuaweiDayOutcome(
            written = mapOf(SyncTally.READINGS to allowed.zip(writes).count { (record, write) -> record is BloodPressureRecord && write == RecordWrite.WRITTEN }),
            skipped = withheld.mapTo(mutableSetOf()) { SkippedSeries(HealthSeries.RECORDS, SkipReason.PERMISSION, setOf(it)) },
        )
    }

    private suspend fun writeHrv(device: BleSensorDevice, entries: List<HuaweiDictionaryEntry>): Set<SkippedSeries> {
        if (HRV_WRITE !in healthConnect.grantedPermissions()) {
            return setOf(SkippedSeries(HealthSeries.HEART_RATE_VARIABILITY, SkipReason.PERMISSION, setOf(HRV_WRITE)))
        }
        val bandDevice = HuaweiDayImport.device(device.bluetoothName, store.bandInfo(device.id)?.name)
        records.insertNewer(entries.mapNotNull { hrv(it, device.idSalt, bandDevice) })
        return emptySet()
    }

    private fun hrv(entry: HuaweiDictionaryEntry, salt: String, device: Device): Record? {
        // Health Connect takes 1 to 200 milliseconds.
        val millis = entry.numbers[HuaweiDictionarySync.HRV_RMSSD]?.takeIf { it in 1.0..200.0 } ?: return null
        val time = Instant.ofEpochMilli(entry.startMillis)
        return HeartRateVariabilityRmssdRecord(
            time = time,
            zoneOffset = zone().rules.getOffset(time),
            heartRateVariabilityMillis = millis,
            metadata = Metadata.autoRecorded(
                device = device,
                clientRecordId = saltedRecordId("$HRV_PREFIX${entry.startMillis}", salt),
                clientRecordVersion = maxOf(entry.modifiedMillis, entry.endMillis),
            ),
        )
    }

    private fun samples(dictionaryClass: Int, entry: HuaweiDictionaryEntry): List<HuaweiWellnessSample> {
        val start = Instant.ofEpochMilli(entry.startMillis)
        val end = Instant.ofEpochMilli(entry.endMillis)
        val values = when (dictionaryClass) {
            HuaweiDictionarySync.EMOTION_CLASS -> listOf(
                HuaweiWellnessMetric.EMOTION to entry.numbers[HuaweiDictionarySync.EMOTION_STATUS],
                HuaweiWellnessMetric.EMOTION_VALENCE to entry.numbers[HuaweiDictionarySync.EMOTION_VALENCE],
                HuaweiWellnessMetric.EMOTION_AROUSAL to entry.numbers[HuaweiDictionarySync.EMOTION_AROUSAL],
            )
            HuaweiDictionarySync.APNEA_CLASS -> listOf(
                HuaweiWellnessMetric.SLEEP_APNEA to entry.numbers[HuaweiDictionarySync.APNEA_LEVEL]?.takeIf { it in 1.0..4.0 },
            )
            // Kept in centimetres; a reading outside what a barometer on the Earth could give is left out.
            HuaweiDictionarySync.ALTITUDE_CLASS -> listOf(
                HuaweiWellnessMetric.ALTITUDE to entry.numbers[HuaweiDictionarySync.ALTITUDE_METRES]
                    ?.takeIf { it in ALTITUDE_METRES_RANGE }
                    ?.let { Math.round(it * CENTIMETRES_A_METRE).toDouble() },
            )
            HuaweiDictionarySync.ARRHYTHMIA_CLASS -> return arrhythmia(entry)
            else -> emptyList()
        }
        return values.mapNotNull { (metric, value) -> value?.let { HuaweiWellnessSample(metric, start, end, it.toLong()) } }
    }

    /** A series the pass knows: its class, the ability bits of which any says a band keeps it, and its name in the log. */
    private class KnownSeries(val dictionaryClass: Int, val bits: List<Int>, val name: String)

    companion object {
        const val HRV_PREFIX = "huawei_hrv_"
        private const val HRV_BIT = 235
        private const val EMOTION_BIT = 206
        private const val APNEA_BIT = 107
        private const val ALTITUDE_BIT = 72
        private const val BLOOD_PRESSURE_BIT = 59

        /** The rhythm checks in each market's build: Europe's, China's and the rest's. */
        private val ARRHYTHMIA_BITS = listOf(255, 168, 113)

        /** A time below this is in seconds (before 1973 in milliseconds). */
        private const val MILLIS_FROM = 100_000_000_000L
        private val ALTITUDE_METRES_RANGE = -1_000.0..10_000.0
        private const val CENTIMETRES_A_METRE = 100
        private val HRV_WRITE = HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class)
        private val PRESSURE_WRITE = HealthPermission.getWritePermission(BloodPressureRecord::class)

        /** In the order they are asked: a few readings before the series with one entry a minute. */
        private val KNOWN = listOf(
            KnownSeries(HuaweiDictionarySync.BLOOD_PRESSURE_CLASS, listOf(BLOOD_PRESSURE_BIT), "blood pressure"),
            KnownSeries(HuaweiDictionarySync.HRV_CLASS, listOf(HRV_BIT), "hrv"),
            KnownSeries(HuaweiDictionarySync.EMOTION_CLASS, listOf(EMOTION_BIT), "mood"),
            KnownSeries(HuaweiDictionarySync.APNEA_CLASS, listOf(APNEA_BIT), "apnea"),
            KnownSeries(HuaweiDictionarySync.ALTITUDE_CLASS, listOf(ALTITUDE_BIT), "altitude"),
            KnownSeries(HuaweiDictionarySync.ARRHYTHMIA_CLASS, ARRHYTHMIA_BITS, "rhythm"),
        )

        /** A check of the rhythm, at its start, or when it was saved where the band gave no start (seconds or milliseconds). */
        internal fun arrhythmia(entry: HuaweiDictionaryEntry): List<HuaweiWellnessSample> {
            val finding = entry.numbers[HuaweiDictionarySync.ARRHYTHMIA_FINDING]?.takeIf { it in 1.0..5.0 } ?: return emptyList()
            val saved = entry.numbers[HuaweiDictionarySync.ARRHYTHMIA_SAVED]?.toLong()?.let { if (it < MILLIS_FROM) it * 1000 else it }
            val startMillis = entry.startMillis.takeIf { it > 0 } ?: saved?.takeIf { it > 0 } ?: return emptyList()
            val start = Instant.ofEpochMilli(startMillis)
            val end = Instant.ofEpochMilli(maxOf(entry.endMillis, startMillis))
            return listOf(HuaweiWellnessSample(HuaweiWellnessMetric.ARRHYTHMIA, start, end, finding.toLong()))
        }

        private fun nameOf(dictionaryClass: Int): String =
            KNOWN.firstOrNull { it.dictionaryClass == dictionaryClass }?.name ?: "class $dictionaryClass"
    }
}
