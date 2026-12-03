package tech.mmarca.openwatch.data.local.wearos

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import tech.mmarca.openwatch.data.local.device.DeviceEntity

/**
 * One minute of a run's dynamics from a Wear OS watch's motion sensors: Health Connect has no
 * record type for them, so the phone keeps them here for OpenLink to hand on. Keyed by the device
 * and the minute; goes with its device's row ([ForeignKey.CASCADE]). The figures are the link's
 * whole units (`WearLinkDynamicsMinute`): tenths, and hundredths of a g for the impact.
 */
@Entity(
    tableName = "run_dynamics_minutes",
    primaryKeys = ["device_id", "minute_millis"],
    foreignKeys = [
        ForeignKey(
            entity = DeviceEntity::class,
            parentColumns = ["id"],
            childColumns = ["device_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["workout_start_millis"])],
)
data class RunDynamicsMinuteEntity(
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "minute_millis") val minuteMillis: Long,
    @ColumnInfo(name = "workout_start_millis") val workoutStartMillis: Long,
    @ColumnInfo(name = "steps") val steps: Int,
    @ColumnInfo(name = "cadence10") val cadence10: Int,
    @ColumnInfo(name = "step_cv10") val stepCv10: Int,
    @ColumnInfo(name = "contact10") val contact10: Int?,
    @ColumnInfo(name = "flight10") val flight10: Int?,
    @ColumnInfo(name = "impact100") val impact100: Int,
    @ColumnInfo(name = "swing10") val swing10: Int?,
    @ColumnInfo(name = "tilt10") val tilt10: Int?,
    @ColumnInfo(name = "impact_asymmetry10") val impactAsymmetry10: Int?,
    @ColumnInfo(name = "contact_asymmetry10") val contactAsymmetry10: Int?,
)
