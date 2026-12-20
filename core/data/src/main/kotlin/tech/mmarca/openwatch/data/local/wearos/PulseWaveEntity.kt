package tech.mmarca.openwatch.data.local.wearos

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import tech.mmarca.openwatch.data.local.device.DeviceEntity

/**
 * The pulse-wave features of one short PPG window of a Wear OS watch at rest (the watch's pulse-wave
 * log): no Health Connect record type fits, and nothing shows them. They are kept for a later
 * comparison with cuff readings. Keyed by the device and the window's start; goes with its device's
 * row ([ForeignKey.CASCADE]). The figures are the link's whole units (`WearLinkPulseWave`).
 */
@Entity(
    tableName = "pulse_wave_windows",
    primaryKeys = ["device_id", "start_millis"],
    foreignKeys = [
        ForeignKey(
            entity = DeviceEntity::class,
            parentColumns = ["id"],
            childColumns = ["device_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["start_millis"])],
)
data class PulseWaveEntity(
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "start_millis") val startMillis: Long,
    @ColumnInfo(name = "beats") val beats: Int,
    @ColumnInfo(name = "detected_beats") val detectedBeats: Int,
    @ColumnInfo(name = "quality100") val quality100: Int,
    @ColumnInfo(name = "interval_millis") val intervalMillis: Int,
    @ColumnInfo(name = "rise10") val rise10: Int,
    @ColumnInfo(name = "width_half10") val widthHalf10: Int?,
    @ColumnInfo(name = "b_over_a1000") val bOverA1000: Int?,
    @ColumnInfo(name = "augmentation1000") val augmentation1000: Int?,
    @ColumnInfo(name = "motion1000") val motion1000: Int?,
    /** The wearer asked for the window ("measure now", 60 s), instead of the daytime log taking it (30 s). */
    @ColumnInfo(name = "on_demand", defaultValue = "0") val onDemand: Boolean = false,
)
