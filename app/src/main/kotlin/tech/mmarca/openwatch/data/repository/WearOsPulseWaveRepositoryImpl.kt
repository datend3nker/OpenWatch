package tech.mmarca.openwatch.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.local.wearos.PulseWaveDao
import tech.mmarca.openwatch.data.local.wearos.PulseWaveEntity
import tech.mmarca.openwatch.data.repository.contract.WearOsPulseWaveRepository
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** A watch's pulse-wave windows in `pulse_wave_windows`, as the link carries them; a window stored again replaces its row. */
@Singleton
class WearOsPulseWaveRepositoryImpl @Inject constructor(
    private val dao: PulseWaveDao,
) : WearOsPulseWaveRepository {

    override suspend fun store(deviceId: String, windows: List<WearLinkPulseWave>) {
        if (windows.isEmpty()) return
        dao.upsert(
            windows.map {
                PulseWaveEntity(
                    deviceId = deviceId,
                    startMillis = it.epochMillis,
                    beats = it.beats,
                    detectedBeats = it.detectedBeats,
                    quality100 = it.quality100,
                    intervalMillis = it.intervalMillis,
                    rise10 = it.rise10,
                    widthHalf10 = it.widthHalf10,
                    bOverA1000 = it.bOverA1000,
                    augmentation1000 = it.augmentation1000,
                    motion1000 = it.motion1000,
                    onDemand = it.onDemand,
                )
            },
        )
    }
}
