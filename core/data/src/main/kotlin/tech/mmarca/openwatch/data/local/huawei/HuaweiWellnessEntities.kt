package tech.mmarca.openwatch.data.local.huawei

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import tech.mmarca.openwatch.data.local.device.DeviceEntity

/**
 * What a Huawei band measures that Health Connect has no record type for (its stress readings,
 * a night's score and figures): this table is their system of record. One table with a [metric]
 * discriminator; the `(device_id, metric, time_millis)` key makes a re-import idempotent. Goes
 * with its device's row ([ForeignKey.CASCADE]).
 */
@Entity(
    tableName = "huawei_wellness_samples",
    primaryKeys = ["device_id", "metric", "time_millis"],
    foreignKeys = [
        ForeignKey(entity = DeviceEntity::class, parentColumns = ["id"], childColumns = ["device_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class HuaweiWellnessSampleEntity(
    @ColumnInfo(name = "device_id") val deviceId: String,
    /** A `HuaweiWellnessMetric`'s stored name. */
    @ColumnInfo(name = "metric") val metric: String,
    /** When the reading starts, UTC milliseconds since the epoch. */
    @ColumnInfo(name = "time_millis") val timeMillis: Long,
    /** When it ends, for a reading over a span (a stress reading, a night); its start otherwise. */
    @ColumnInfo(name = "end_millis") val endMillis: Long,
    /** Stored as the band gave it, in the metric's own units. */
    @ColumnInfo(name = "value") val value: Long,
)

@Dao
interface HuaweiWellnessDao {

    /** Upserts a batch; an overlapping window rewrites the same rows. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(samples: List<HuaweiWellnessSampleEntity>)

    /** One band's samples of [metric] starting in `[fromMillis, toMillis)`, oldest first. */
    @Query(
        "SELECT * FROM huawei_wellness_samples WHERE device_id = :deviceId AND metric = :metric " +
            "AND time_millis >= :fromMillis AND time_millis < :toMillis ORDER BY time_millis",
    )
    suspend fun samplesBetween(deviceId: String, metric: String, fromMillis: Long, toMillis: Long): List<HuaweiWellnessSampleEntity>

    /** One band's most recent sample of [metric], or null when none was synced. */
    @Query("SELECT * FROM huawei_wellness_samples WHERE device_id = :deviceId AND metric = :metric ORDER BY time_millis DESC LIMIT 1")
    suspend fun latest(deviceId: String, metric: String): HuaweiWellnessSampleEntity?
}
