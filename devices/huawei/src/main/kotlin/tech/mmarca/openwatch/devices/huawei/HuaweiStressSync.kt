package tech.mmarca.openwatch.devices.huawei

import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.HuaweiWellnessRepository
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.HuaweiWellnessMetric
import tech.mmarca.openwatch.domain.model.HuaweiWellnessSample

/**
 * A band's stress readings into its own table (Health Connect has no type for stress): the
 * stress file from a little before the newest reading kept, or [HuaweiDaySync.FIRST_SYNC] back.
 */
@Singleton
class HuaweiStressSync(
    private val store: HuaweiStore,
    private val wellness: HuaweiWellnessRepository,
    private val now: () -> Instant,
) {
    @Inject
    constructor(store: HuaweiStore, wellness: HuaweiWellnessRepository) : this(store, wellness, Instant::now)

    private val log = HuaweiLog

    /** Whether a band with [capabilities] measures stress on its own and hands it over as a file. */
    fun applies(capabilities: HuaweiCapabilities): Boolean = HuaweiStress.available(capabilities) && capabilities.stressOnFileService

    /** The number of readings kept. */
    suspend fun sync(device: BleSensorDevice, link: HuaweiLink): Int {
        val end = now()
        val start = wellness.latest(device.id, HuaweiWellnessMetric.STRESS)?.end?.minus(OVERLAP) ?: end.minus(HuaweiDaySync.FIRST_SYNC)
        val file = HuaweiFileDownload(link).download(FILE_NAME, HuaweiFileType.RRI, start.epochSecond, end.epochSecond)
        val readings = HuaweiStressFile.readings(file)
        wellness.upsert(
            device.id,
            readings.flatMap { reading ->
                val from = Instant.ofEpochSecond(reading.startEpochSecond)
                val to = Instant.ofEpochSecond(reading.endEpochSecond)
                listOf(
                    HuaweiWellnessSample(HuaweiWellnessMetric.STRESS, from, to, reading.score.toLong()),
                    HuaweiWellnessSample(HuaweiWellnessMetric.STRESS_LEVEL, from, to, reading.level.toLong()),
                )
            },
        )
        // The band's newest reading is what its measuring can be started from again.
        readings.maxByOrNull { it.endEpochSecond }?.calibration()?.let { newest ->
            val kept = store.stressCalibration(device.id)
            if (kept == null || newest.endEpochSecond > kept.endEpochSecond) store.putStressCalibration(device.id, newest)
        }
        log.log("stress: ${file.size} byte(s), ${readings.size} reading(s)")
        return readings.size
    }

    private companion object {
        const val FILE_NAME = "rrisqi_data.bin"
        val OVERLAP: Duration = Duration.ofHours(1)
    }
}
