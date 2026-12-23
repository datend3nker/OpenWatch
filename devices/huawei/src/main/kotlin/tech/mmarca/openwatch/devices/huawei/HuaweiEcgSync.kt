package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.healthcalculations.signal.EcgHeartRate
import tech.mmarca.openwatch.data.repository.contract.HuaweiEcgRepository
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.wearlink.WearLinkEcg

/**
 * A band's ECGs into the app's ECG tables, as a Wear OS watch's go: the file from just after the
 * newest kept, or [HuaweiDaySync.FIRST_SYNC] back. Each trace gets the heart rate and rhythm the
 * watch app reads from its own ([EcgHeartRate]), and the band's average where those read nothing;
 * the trace is in true millivolts, so it is kept unscaled.
 */
@Singleton
class HuaweiEcgSync(
    private val ecgs: HuaweiEcgRepository,
    private val now: () -> Instant,
) {
    @Inject
    constructor(ecgs: HuaweiEcgRepository) : this(ecgs, Instant::now)

    private val log = HuaweiLog

    fun applies(capabilities: HuaweiCapabilities): Boolean = HuaweiEcgFile.available(capabilities)

    /** The number of recordings kept. */
    suspend fun sync(device: BleSensorDevice, link: HuaweiLink): Int {
        val end = now()
        val start = ecgs.latestStart(device.id)?.let { Instant.ofEpochMilli(it).plusSeconds(1) } ?: end.minus(HuaweiDaySync.FIRST_SYNC)
        val file = try {
            HuaweiFileDownload(link).download(HuaweiEcgFile.FILE_NAME, HuaweiFileType.ECG, start.epochSecond, end.epochSecond)
        } catch (error: HuaweiProtocolException) {
            // A band whose ECG app was never set up may not hand the file over: the rest of the sync goes on.
            if (link.isRevoked || error is HuaweiLinkLostException) throw error
            log.log("ecg not read: ${error::class.simpleName}")
            return 0
        }
        val kept = HuaweiEcgFile.parse(file, end.epochSecond).filter { it.sampleRateHz > 0 && it.samples.isNotEmpty() }.map { reading ->
            val millivolts = reading.millivolts()
            val result = EcgHeartRate.of(millivolts, reading.sampleRateHz)
            val (recording, chunks) = WearLinkEcg.of(reading.startEpochSecond * 1000, reading.sampleRateHz, millivolts, result, calibrated = true)
            val withRate = if (recording.bpm == null && reading.averageHeartRate > 0) recording.copy(bpm = reading.averageHeartRate) else recording
            withRate to chunks
        }
        ecgs.store(device.id, kept.map { it.first }, kept.flatMap { it.second })
        log.log("ecg: ${file.size} byte(s), ${kept.size} recording(s)")
        return kept.size
    }
}
