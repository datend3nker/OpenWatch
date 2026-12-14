package tech.mmarca.openwatch.devices.omron

import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.DeviceLog
import tech.mmarca.openwatch.devices.core.RadioLeaseBusyException
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.devices.core.ble.GattLinkException
import tech.mmarca.openwatch.devices.core.measure.MeasurementSink
import tech.mmarca.openwatch.devices.core.measure.PushedMeasurement
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncPhase
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncPort
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncProgress
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.SyncFailure
import tech.mmarca.openwatch.devices.core.sync.SyncTrigger
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * A monitor's sync: a session resumed with the key its pairing left, its memory read whole
 * (thirty readings at most), its clock set right when it is off, and every reading taken since
 * the last one handed to the [MeasurementSink], which keeps it before Health Connect has it.
 *
 * What is new is told by the readings' numbers, against the last one taken; what the monitor
 * held when it was paired is never imported. The memory as read is kept with the monitor
 * ([OmronStore.readings]), each reading with what became of it.
 */
@Singleton
class OmronSyncService(
    private val registry: DeviceRegistry,
    private val store: OmronStore,
    private val radio: OmronRadio,
    private val sink: MeasurementSink,
    private val watch: OmronReadingWatch,
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
) : DeviceSyncPort {

    @Inject
    constructor(
        registry: DeviceRegistry,
        store: OmronStore,
        radio: OmronRadio,
        sink: MeasurementSink,
        watch: OmronReadingWatch,
    ) : this(registry, store, radio, sink, watch, Instant::now, ZoneId::systemDefault)

    private val log = DeviceLog("Omron")

    override fun canSync(device: BleSensorDevice): Boolean = device.integration == OmronFamily.INTEGRATION

    override suspend fun sync(
        device: BleSensorDevice,
        trigger: SyncTrigger,
        onProgress: ((DeviceSyncProgress) -> Unit)?,
    ): DeviceSyncResult =
        try {
            readAndKeep(device, onProgress)
        } finally {
            // Read, failed or stopped part-way: a sync its new reading started is over.
            watch.onSyncEnded(device.id)
        }

    private suspend fun readAndKeep(device: BleSensorDevice, onProgress: ((DeviceSyncProgress) -> Unit)?): DeviceSyncResult {
        val model = store.model(device.id) ?: OmronModel.named(device.bluetoothName)
        val key = store.key(device.id)
        // No key: one sealed under a Keystore key the phone lost, or a row from a restore.
        if (model == null || key == null) return DeviceSyncResult.Failed(PAIR_AGAIN)
        onProgress?.invoke(DeviceSyncProgress(DeviceSyncPhase.HANDSHAKE))
        val memory = try {
            radio.withTransport(device.address, RadioLeaseOwner.SYNC) { transport ->
                read(OmronSession(transport, model), key, onProgress)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: RadioLeaseBusyException) {
            return DeviceSyncResult.Failed(SyncFailure.RadioBusy)
        } catch (refused: OmronRefusedException) {
            // It keeps another key: it was paired again, with this phone or another. Its
            // readings no longer start a sync that could only be refused again.
            log.log("session refused, ${refused.code?.let { "code $it" } ?: "by ending the link"}")
            store.putRefused(device.id, true)
            return DeviceSyncResult.Failed(PAIR_AGAIN)
        } catch (error: GattLinkException) {
            log.log("sync ended: ${error::class.simpleName} (${(error as? OmronProtocolException)?.message ?: "link"})")
            return DeviceSyncResult.Failed(SyncFailure.Unreachable)
        } catch (error: OmronProtocolException) {
            log.log("sync ended: ${error::class.simpleName} (${(error as? OmronProtocolException)?.message ?: "link"})")
            return DeviceSyncResult.Failed(SyncFailure.Interrupted)
        } catch (error: Exception) {
            return DeviceSyncResult.Failed(SyncFailure.Unknown(error))
        }
        return keep(device, memory)
    }

    /** What one session brings: the memory, and the monitor's clock as it stood before it was touched. */
    private class Memory(val slots: List<ByteArray>, val monitorNow: LocalDateTime?, val readAt: Instant)

    private suspend fun read(session: OmronSession, key: ByteArray, onProgress: ((DeviceSyncProgress) -> Unit)?): Memory {
        session.resume(key)
        session.openMemory()
        onProgress?.invoke(DeviceSyncProgress(DeviceSyncPhase.DOWNLOADING))
        val memory = try {
            val slots = session.slots()
            val clock = session.clock()
            val readAt = now()
            Memory(slots, OmronClock.time(clock), readAt).also { setClockRight(session, clock, it) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            runSuspendCatching { session.closeMemory(failed = true) }
            throw error
        }
        // The readings are in hand: a close that goes wrong does not lose them.
        runSuspendCatching { session.closeMemory() }
        return memory
    }

    /** Sets the monitor's clock when it holds none or is off by more than [CLOCK_SLACK]. A failure leaves it for the next sync. */
    private suspend fun setClockRight(session: OmronSession, clock: ByteArray, memory: Memory) {
        val phone = LocalDateTime.ofInstant(memory.readAt, zone())
        val off = memory.monitorNow?.let { Duration.between(it, phone).abs() }
        if (off != null && off <= CLOCK_SLACK) return
        try {
            session.setClock(clock, phone)
            log.log("clock set")
        } catch (error: CancellationException) {
            throw error
        } catch (error: OmronProtocolException) {
            log.log("clock not set: ${error::class.simpleName}")
        }
    }

    /** Hands the readings taken since the last one to the sink, then keeps the memory and moves the last number on. */
    private suspend fun keep(device: BleSensorDevice, memory: Memory): DeviceSyncResult {
        val readings = classified(device, memory)
        val known = store.readings(device.id).mapNotNullTo(mutableSetOf()) { it.slotHex }
        val fresh = readings.filter { it.state == OmronReading.State.TAKEN && it.slotHex !in known }
        val outcome = sink.accept(
            device,
            fresh.mapNotNull { reading -> reading.record?.let { PushedMeasurement(OmronMeasurementRecords.key(it), reading.encode()) } },
        )
        // After the sink has them: a stop between the two hands the same readings over again, under the same keys.
        val lastBefore = store.lastNumber(device.id)
        // It took the key. A link lost by chance on the proof reads as a refusal, and ends here.
        if (store.isRefused(device.id)) store.putRefused(device.id, false)
        store.putReadings(device.id, readings)
        store.baseline(device.id, readings.mapNotNull { it.record })
        // The next reading is listened for from here, whatever Health Connect made of these.
        watch.onRead(device.id, newestMoved = store.lastNumber(device.id) != lastBefore)
        log.log("${fresh.size} new reading(s), ${outcome.written} written")
        val result = outcome.asReadingsResult()
        if (result is DeviceSyncResult.Succeeded) registry.markSynced(device.id, memory.readAt)
        return result
    }

    /**
     * Each reading of the memory with what becomes of it. One already kept stays as it was
     * kept. Of the others, those numbered after the last one taken are new, and dated from the
     * monitor's clock; the rest were there before the monitor was paired. In a memory never
     * looked at since the pairing (the monitor would not show it then) there is no last one,
     * and a reading is new when it was taken after the pairing, which set the monitor's clock.
     */
    private fun classified(device: BleSensorDevice, memory: Memory): List<OmronReading> {
        val deviceId = device.id
        val kept = store.readings(deviceId).associateBy { it.slotHex }
        val baselined = store.isBaselined(deviceId)
        val last = store.lastNumber(deviceId)
        val pairedAt = store.pairedAt(deviceId) ?: device.addedAt
        val zone = zone()
        return memory.slots.mapNotNull { slot ->
            val record = OmronRecord.parse(slot) ?: return@mapNotNull null
            val hex = slot.toHexString()
            kept[hex] ?: run {
                val at = OmronReading.takenAt(record.time, memory.monitorNow, memory.readAt, zone)
                val isNew = if (baselined) {
                    last == null || OmronRecord.isAfter(record.number, last)
                } else {
                    at != null && !at.isBefore(pairedAt)
                }
                val state = when {
                    !isNew -> OmronReading.State.BEFORE_PAIRING
                    at == null -> OmronReading.State.UNDATED
                    else -> OmronReading.State.TAKEN
                }
                OmronReading(state, at?.toEpochMilli(), zone.rules.getOffset(at ?: memory.readAt).totalSeconds, hex)
            }
        }
    }

    private companion object {
        /** How far the monitor's clock may be off before a sync sets it. */
        val CLOCK_SLACK: Duration = Duration.ofSeconds(60)

        val PAIR_AGAIN = SyncFailure.Described(R.string.omron_sync_pair_again)
    }
}
