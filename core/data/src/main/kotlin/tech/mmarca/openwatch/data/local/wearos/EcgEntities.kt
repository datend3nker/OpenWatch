package tech.mmarca.openwatch.data.local.wearos

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import tech.mmarca.openwatch.data.local.device.DeviceEntity

/**
 * An ECG recorded on a Wear OS watch: Health Connect has no record type for one, so the phone keeps
 * it here for OpenLink to hand on. Keyed by the device and its first sample; goes with its device's
 * row ([ForeignKey.CASCADE]). The figures are the link's (`WearLinkEcgRecording`): the rhythm is the
 * name of health-calculations' `EcgHeartRate.Rhythm`, null where the trace gave none.
 */
@Entity(
    tableName = "ecg_recordings",
    primaryKeys = ["device_id", "start_millis"],
    foreignKeys = [
        ForeignKey(entity = DeviceEntity::class, parentColumns = ["id"], childColumns = ["device_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["start_millis"])],
)
data class EcgRecordingEntity(
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "start_millis") val startMillis: Long,
    @ColumnInfo(name = "sample_rate_hz") val sampleRateHz: Int,
    @ColumnInfo(name = "sample_count") val sampleCount: Int,
    @ColumnInfo(name = "bpm") val bpm: Int?,
    @ColumnInfo(name = "rhythm") val rhythm: String?,
    @ColumnInfo(name = "irregularity1000") val irregularity1000: Int?,
    @ColumnInfo(name = "p_wave") val pWave: Boolean?,
)

/**
 * A piece of an ECG's trace, as the link carries it: the samples from [chunkMillis] on, in microvolts
 * as 16-bit little-endian integers, `Short.MIN_VALUE` for a sample not got. Keyed by the device and its
 * first sample; [recordingMillis] is its recording's [EcgRecordingEntity.startMillis]. A chunk can come
 * before its recording, so no foreign key ties them; both go with the device.
 */
@Entity(
    tableName = "ecg_trace_chunks",
    primaryKeys = ["device_id", "chunk_millis"],
    foreignKeys = [
        ForeignKey(entity = DeviceEntity::class, parentColumns = ["id"], childColumns = ["device_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["device_id", "recording_millis"])],
)
data class EcgTraceChunkEntity(
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "chunk_millis") val chunkMillis: Long,
    @ColumnInfo(name = "recording_millis") val recordingMillis: Long,
    @ColumnInfo(name = "microvolts", typeAffinity = ColumnInfo.BLOB) val microvolts: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is EcgTraceChunkEntity && deviceId == other.deviceId &&
        chunkMillis == other.chunkMillis && recordingMillis == other.recordingMillis && microvolts.contentEquals(other.microvolts)

    override fun hashCode(): Int = (deviceId.hashCode() * 31 + chunkMillis.hashCode()) * 31 + microvolts.contentHashCode()
}
