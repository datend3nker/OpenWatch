package tech.mmarca.openwatch.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.openwatch.data.local.wearos.PulseWaveDao
import tech.mmarca.openwatch.data.repository.contract.CuffReadingSource
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.PulseWaveWindowSource
import tech.mmarca.openwatch.devices.omron.OmronFamily
import tech.mmarca.openwatch.devices.omron.OmronReading
import tech.mmarca.openwatch.devices.omron.OmronStore
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/**
 * The Omron monitors' readings as cuff readings for the pairing with the watch's pulse-wave windows: those taken
 * since a monitor was paired, with a time, and without the monitor's flag for a moving body or a loose cuff.
 */
@Singleton
class OmronCuffReadingSource @Inject constructor(
    private val registry: DeviceRegistry,
    private val store: OmronStore,
) : CuffReadingSource {

    override suspend fun readings(): List<CuffReading> =
        registry.devices.filter { it.integration == OmronFamily.INTEGRATION }
            .flatMap { store.readings(it.id) }
            .mapNotNull { reading ->
                val record = reading.record ?: return@mapNotNull null
                val at = reading.atMillis ?: return@mapNotNull null
                if (reading.state != OmronReading.State.TAKEN || record.bodyMovement || record.cuffLoose) return@mapNotNull null
                CuffReading(at, record.systolicMmHg, record.diastolicMmHg, record.pulseBpm)
            }
            .sortedBy { it.atMillis }
}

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
