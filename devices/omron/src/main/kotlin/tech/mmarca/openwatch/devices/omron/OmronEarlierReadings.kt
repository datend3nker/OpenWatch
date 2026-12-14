package tech.mmarca.openwatch.devices.omron

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.devices.core.measure.MeasurementOutcome
import tech.mmarca.openwatch.devices.core.measure.MeasurementSink
import tech.mmarca.openwatch.devices.core.measure.PushedMeasurement
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SkipReason
import tech.mmarca.openwatch.devices.core.sync.SkippedSeries
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The readings a monitor held when it was added, which no sync writes: handed on to Health
 * Connect when the user asks for them, each at the time the monitor stamped it, under the id a
 * sync would have given it, so one written before (the monitor added a second time) is the
 * same record.
 *
 * Only a reading with a time can go: one the monitor took before its clock was ever set
 * carries a stamp that is no time, and stays as it is. Nothing is dialled: the memory was kept
 * when the monitor was paired, and at each sync since.
 */
@Singleton
class OmronEarlierReadings @Inject constructor(
    private val store: OmronStore,
    private val sink: MeasurementSink,
) {

    /** Hands [device]'s earlier readings on, and keeps them as handed on. Never throws, bar cancellation. */
    suspend fun import(device: BleSensorDevice): DeviceSyncResult {
        val kept = store.readings(device.id)
        val earlier = kept.filter { it.isEarlierWithTime }
        val handedOn = earlier.map { it.copy(state = OmronReading.State.TAKEN) }
        val outcome = sink.accept(
            device,
            handedOn.mapNotNull { reading -> reading.record?.let { PushedMeasurement(OmronMeasurementRecords.key(it), reading.encode()) } },
        )
        // After the sink has them, as a sync does: a stop between the two leaves them to be asked for again.
        store.putReadings(device.id, kept.map { if (it in earlier) it.copy(state = OmronReading.State.TAKEN) else it })
        return outcome.asReadingsResult()
    }
}

/**
 * A reading from before the monitor was added that it put a time on: what [OmronEarlierReadings]
 * can hand on. The stamp is asked again, not only the time kept: a reading kept by a version
 * that took a stamp of no time for a date has one.
 */
val OmronReading.isEarlierWithTime: Boolean
    get() = state == OmronReading.State.BEFORE_PAIRING && atMillis != null && record?.time != null

/** What the sink made of a monitor's readings, as a sync's result: the count written, the grants the rest wait for, its failure. */
internal fun MeasurementOutcome.asReadingsResult(): DeviceSyncResult {
    val written = DeviceSyncResult.Succeeded(
        written = mapOf(SyncTally.READINGS to written),
        skipped = if (withheld.isEmpty()) {
            emptySet()
        } else {
            setOf(SkippedSeries(HealthSeries.RECORDS, SkipReason.PERMISSION, withheld))
        },
    )
    return failure?.let { DeviceSyncResult.Failed(it, partial = written) } ?: written
}
