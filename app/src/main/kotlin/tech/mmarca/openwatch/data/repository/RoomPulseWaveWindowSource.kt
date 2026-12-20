package tech.mmarca.openwatch.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.local.wearos.PulseWaveDao
import tech.mmarca.openwatch.data.repository.contract.PulseWaveWindowSource
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** A watch's pulse-wave windows from `pulse_wave_windows`, as the link carried them. */
@Singleton
class RoomPulseWaveWindowSource @Inject constructor(private val dao: PulseWaveDao) : PulseWaveWindowSource {

    override suspend fun since(deviceId: String, sinceMillis: Long): List<WearLinkPulseWave> =
        dao.sinceFor(deviceId, sinceMillis).map {
            WearLinkPulseWave(
                epochMillis = it.startMillis,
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
        }
}
