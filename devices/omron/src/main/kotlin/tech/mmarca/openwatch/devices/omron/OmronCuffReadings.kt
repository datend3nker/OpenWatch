package tech.mmarca.openwatch.devices.omron

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.openwatch.data.repository.contract.CuffReadingSource
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry

/**
 * The monitors' readings as cuff readings, for the pairing with the watch's pulse-wave windows: those taken since a
 * monitor was added, with a time, and without the monitor's flag for a moving body or a loose cuff.
 */
@Singleton
class OmronCuffReadings @Inject constructor(
    private val registry: DeviceRegistry,
    private val store: OmronStore,
) : CuffReadingSource {

    override suspend fun readings(): List<CuffReading> =
        registry.devices.filter { it.integration == OmronFamily.INTEGRATION }
            .flatMap { device ->
                // The import of the earlier readings marks them TAKEN too: only those taken since the pairing count, as the sync decides it.
                val pairedAt = (store.pairedAt(device.id) ?: device.addedAt).toEpochMilli()
                store.readings(device.id).filter { (it.atMillis ?: Long.MIN_VALUE) >= pairedAt }
            }
            .mapNotNull { reading ->
                val record = reading.record ?: return@mapNotNull null
                val at = reading.atMillis ?: return@mapNotNull null
                if (reading.state != OmronReading.State.TAKEN || record.bodyMovement || record.cuffLoose) return@mapNotNull null
                CuffReading(at, record.systolicMmHg, record.diastolicMmHg, record.pulseBpm)
            }
            .sortedBy { it.atMillis }
}
