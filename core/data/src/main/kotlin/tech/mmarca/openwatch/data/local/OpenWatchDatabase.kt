package tech.mmarca.openwatch.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import tech.mmarca.openwatch.data.local.device.DeviceDao
import tech.mmarca.openwatch.data.local.device.DeviceEntity
import tech.mmarca.openwatch.data.local.device.DeviceStateDao
import tech.mmarca.openwatch.data.local.device.DeviceStateEntity
import tech.mmarca.openwatch.data.local.garmin.GarminSleepMinuteDao
import tech.mmarca.openwatch.data.local.garmin.GarminSleepMinuteEntity
import tech.mmarca.openwatch.data.local.garmin.GarminWellnessDao
import tech.mmarca.openwatch.data.local.garmin.GarminWellnessSampleEntity
import tech.mmarca.openwatch.data.local.huawei.HuaweiWellnessDao
import tech.mmarca.openwatch.data.local.huawei.HuaweiWellnessSampleEntity
import tech.mmarca.openwatch.data.local.scale.ScaleWeighInDao
import tech.mmarca.openwatch.data.local.scale.ScaleWeighInEntity
import tech.mmarca.openwatch.data.local.wearos.EcgDao
import tech.mmarca.openwatch.data.local.wearos.EcgRecordingEntity
import tech.mmarca.openwatch.data.local.wearos.EcgTraceChunkEntity
import tech.mmarca.openwatch.data.local.wearos.PulseWaveDao
import tech.mmarca.openwatch.data.local.wearos.PulseWaveEntity
import tech.mmarca.openwatch.data.local.wearos.RunDynamicsDao
import tech.mmarca.openwatch.data.local.wearos.RunDynamicsMinuteEntity

/**
 * What the devices keep on the phone: the registry of paired devices and what each
 * integration keeps per device, the Garmin watch-only samples and sleep minutes Health Connect
 * has no record type for, and the scale's weigh-ins until each is written. The three device
 * tables were named as OpenVitals' are; since version 2 each also keys its rows by the device's
 * id salt, which OpenVitals' do not. Since version 3 it also keeps a Wear OS watch's run
 * dynamics, which Health Connect has no record type for either, since version 4 its ECGs
 * with their traces, since version 5 the pulse-wave features of its short PPG windows, and since
 * version 7 what a Huawei band measures that Health Connect has no type for.
 *
 * Room is at version 7. A change means the next `MIGRATION_n_n+1` and a bump, never
 * `fallbackToDestructiveMigration`; [OpenWatchMigrations] holds them.
 */
@Database(
    entities = [
        GarminWellnessSampleEntity::class,
        GarminSleepMinuteEntity::class,
        ScaleWeighInEntity::class,
        DeviceEntity::class,
        DeviceStateEntity::class,
        RunDynamicsMinuteEntity::class,
        EcgRecordingEntity::class,
        EcgTraceChunkEntity::class,
        PulseWaveEntity::class,
        HuaweiWellnessSampleEntity::class,
    ],
    version = OpenWatchDatabase.VERSION,
    exportSchema = true,
)
abstract class OpenWatchDatabase : RoomDatabase() {
    abstract fun garminWellnessDao(): GarminWellnessDao
    abstract fun garminSleepMinuteDao(): GarminSleepMinuteDao
    abstract fun scaleWeighInDao(): ScaleWeighInDao
    abstract fun deviceDao(): DeviceDao
    abstract fun deviceStateDao(): DeviceStateDao
    abstract fun runDynamicsDao(): RunDynamicsDao
    abstract fun ecgDao(): EcgDao
    abstract fun pulseWaveDao(): PulseWaveDao

    abstract fun huaweiWellnessDao(): HuaweiWellnessDao

    companion object {
        const val VERSION = 7
        const val NAME = "openwatch.db"
    }
}
