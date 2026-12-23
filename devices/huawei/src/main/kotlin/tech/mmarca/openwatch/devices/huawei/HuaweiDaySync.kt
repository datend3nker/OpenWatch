package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.HealthRecordStore
import tech.mmarca.openwatch.data.repository.RecordWrite
import tech.mmarca.openwatch.data.repository.insertNewer
import tech.mmarca.openwatch.data.repository.partitionByWriteGrant
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SkipReason
import tech.mmarca.openwatch.devices.core.sync.SkippedSeries
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/** What a pass over the band's day data wrote and left out. */
class HuaweiDayOutcome(val written: Map<SyncTally, Int>, val skipped: Set<SkippedSeries>)

/**
 * A band's day data into Health Connect: its minutes since the last written one (a little
 * before it, as the band may still add to a minute it had begun; at most [FIRST_SYNC] back for
 * a band never read), mapped by [HuaweiDayImport] and written where the write grant is in.
 * A type whose grant is missing is left out and named; the cursor moves on regardless, so the
 * band is not read over and over for a grant the wearer does not give.
 */
@Singleton
class HuaweiDaySync(
    private val store: HuaweiStore,
    private val records: HealthRecordStore,
    private val healthConnect: HealthConnectReads,
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
) {
    @Inject
    constructor(store: HuaweiStore, records: HealthRecordStore, healthConnect: HealthConnectReads) :
        this(store, records, healthConnect, Instant::now, ZoneId::systemDefault)

    private val log = HuaweiLog

    suspend fun sync(device: BleSensorDevice, link: HuaweiLink, onFrame: (Int, Int) -> Unit): HuaweiDayOutcome {
        val end = now()
        val start = store.dayCursor(device.id)?.let { Instant.ofEpochSecond(it).minus(OVERLAP) } ?: end.minus(FIRST_SYNC)
        val minutes = HuaweiFitnessData(link).minutes(start.epochSecond, end.epochSecond, onFrame)
        if (minutes.isEmpty()) return HuaweiDayOutcome(emptyMap(), emptySet())
        val all = HuaweiDayImport.records(minutes, zone(), device.idSalt, HuaweiDayImport.device(device.bluetoothName, store.bandInfo(device.id)?.name))
        val (allowed, withheld) = partitionByWriteGrant(all, healthConnect.grantedPermissions())
        val writes = if (allowed.isEmpty()) emptyList() else records.insertNewer(allowed)
        val written = allowed.zip(writes).filter { it.second == RecordWrite.WRITTEN }.map { it.first }
        store.putDayCursor(device.id, minutes.maxOf { it.startEpochSecond })
        log.log("day: ${minutes.size} minute(s), ${written.size} record(s) written, ${withheld.size} grant(s) missing")
        return HuaweiDayOutcome(
            written = mapOf(
                SyncTally.STEP_MINUTES to written.count { it is StepsRecord },
                SyncTally.HEART_RATE_SAMPLES to written.filterIsInstance<HeartRateRecord>().sumOf { it.samples.size },
            ),
            skipped = withheld.mapNotNullTo(mutableSetOf()) { permission ->
                SERIES_BY_PERMISSION[permission]?.let { SkippedSeries(it, SkipReason.PERMISSION, setOf(permission)) }
            },
        )
    }

    companion object {
        /** How far back a band never read is asked for: more than a band keeps. */
        val FIRST_SYNC: Duration = Duration.ofDays(30)

        /** How far before the last written minute a sync starts again. */
        val OVERLAP: Duration = Duration.ofHours(2)

        private val SERIES_BY_PERMISSION: Map<String, HealthSeries> = mapOf(
            StepsRecord::class to HealthSeries.STEPS,
            DistanceRecord::class to HealthSeries.STEPS,
            ActiveCaloriesBurnedRecord::class to HealthSeries.WALKING_ENERGY,
            HeartRateRecord::class to HealthSeries.RECORDS,
            OxygenSaturationRecord::class to HealthSeries.OXYGEN_SATURATION,
            RestingHeartRateRecord::class to HealthSeries.RESTING_HEART_RATE,
        ).mapKeys { (type, _) -> HealthPermission.getWritePermission(type) }
    }
}
