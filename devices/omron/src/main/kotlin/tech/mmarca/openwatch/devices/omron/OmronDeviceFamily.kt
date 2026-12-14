package tech.mmarca.openwatch.devices.omron

import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.DeviceStateRepository
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.DeviceLog
import tech.mmarca.openwatch.devices.core.DevicePairing
import tech.mmarca.openwatch.devices.core.DevicePairingResult
import tech.mmarca.openwatch.devices.core.PairingFailure
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.devices.core.pairing.WatchPairingPort
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration

/** The family's names. Its id, its kind and its record ids are stored (the registry, Health Connect): do not rename them. */
object OmronFamily {

    /** The family's persisted name: its devices' `integration`, its key in the `DeviceFamily` map. */
    const val FAMILY_ID = "OMRON"

    val INTEGRATION = DeviceIntegration(FAMILY_ID)

    /** The kind a monitor is registered as: the name the standard profiles' family gives its own. */
    val BLOOD_PRESSURE_MONITOR = BleDeviceKind("BLOOD_PRESSURE_MONITOR")
}

/**
 * The Omron blood pressure monitors that speak the secure session, as one family: the X2+
 * Connect and the M2+ Connect. They pair through the app's add flow.
 *
 * A monitor is found by Omron's service and by its name; it is paired while its display blinks
 * `-P-`, which its advertisement says. The pairing is the session's own: a key agreed over the
 * link, which the monitor keeps once the session set its clock and closed, and which the phone
 * keeps sealed. There is no Android bond and no association: the monitor wants a plain link,
 * so a bond someone made in Android's settings is removed before it is dialled, and it is
 * read when a sync dials it ([OmronSyncService]), which a reading it takes starts
 * ([OmronReadingWatch]).
 */
@Singleton
class OmronDeviceFamily(
    private val registry: DeviceRegistry,
    private val state: DeviceStateRepository,
    private val store: OmronStore,
    private val radio: OmronRadio,
    private val pairingPort: WatchPairingPort,
    private val watch: OmronReadingWatch,
    private val now: () -> LocalDateTime,
    private val zone: () -> ZoneId,
) : DeviceFamily, DevicePairing {

    @Inject
    constructor(
        registry: DeviceRegistry,
        state: DeviceStateRepository,
        store: OmronStore,
        radio: OmronRadio,
        pairingPort: WatchPairingPort,
        watch: OmronReadingWatch,
    ) : this(registry, state, store, radio, pairingPort, watch, LocalDateTime::now, ZoneId::systemDefault)

    private val log = DeviceLog("Omron")

    override val id: String = OmronFamily.FAMILY_ID

    override fun owns(device: BleSensorDevice): Boolean = device.integration == OmronFamily.INTEGRATION

    override fun features(device: BleSensorDevice): Set<DeviceFeature> = setOf(DeviceFeature.SYNC)

    override val pairing: DevicePairing = this

    override val scanServiceUuids: Set<String> = setOf(OmronGatt.SERVICE)

    /** A monitor of a model this version reads, saying so under Omron's own company id. */
    override fun claim(device: BleDiscoveredDevice): BleDeviceKind? =
        OmronFamily.BLOOD_PRESSURE_MONITOR.takeIf {
            OmronModel.named(device.name) != null && OmronGatt.COMPANY_ID in device.manufacturerData
        }

    override suspend fun pair(device: BleDiscoveredDevice, displayName: String): DevicePairingResult {
        val model = OmronModel.named(device.name) ?: return DevicePairingResult.Failed(PairingFailure.UNREACHABLE)
        val advertised = OmronAdvertisement.parse(
            device.manufacturerData[OmronGatt.COMPANY_ID]?.let { hex -> runCatching { hex.hexToByteArray() }.getOrNull() },
        )
        // Outside its pairing mode the monitor answers a pairing with a refusal; no need to dial for it.
        if (advertised?.pairingMode != true) {
            return DevicePairingResult.Failed(PairingFailure.NOT_IN_PAIRING_MODE)
        }
        // A bond made in Android's own Bluetooth settings has Android secure the link as it comes
        // up, and the monitor then refuses the pairing. It is dropped: the monitor wants none.
        pairingPort.removeBond(device.address)
        delay(BOND_REMOVAL_MILLIS)
        val paired = try {
            radio.withTransport(device.address, RadioLeaseOwner.SYNC) { transport -> pairOver(transport, model) }
        } catch (error: CancellationException) {
            throw error
        } catch (refused: OmronRefusedException) {
            // It left its pairing mode before the request reached it.
            log.log("pairing refused, ${refused.code?.let { "code $it" } ?: "by ending the link"}")
            return DevicePairingResult.Failed(PairingFailure.NOT_IN_PAIRING_MODE)
        } catch (error: Exception) {
            log.log("pairing ended: ${error::class.simpleName} (${(error as? OmronProtocolException)?.message ?: "link"})")
            return DevicePairingResult.Failed(PairingFailure.UNREACHABLE)
        }
        val row = registry.addDevice(
            displayName = displayName,
            address = device.address,
            bluetoothName = device.name,
            capabilities = emptySet(),
            kind = OmronFamily.BLOOD_PRESSURE_MONITOR,
            integration = OmronFamily.INTEGRATION,
        )
        store.putModel(row.id, model)
        store.putKey(row.id, paired.key)
        store.putPairedAt(row.id, now().atZone(zone()).toInstant())
        // What the monitor held when it was paired is not this app's to import: only what comes after.
        paired.slots?.let { slots -> keepAsFound(row.id, slots) }
        // The count it advertised stands for what it holds now: the next one is a reading to fetch.
        advertised.readingCounter?.let { store.putCounter(row.id, it) }
        watch.listen()
        log.log("paired, ${paired.slots?.size ?: 0} slot(s) seen")
        return DevicePairingResult.Paired(row.id)
    }

    /**
     * The pairing session: the key agreed, the settings mirrored and the clock set, the memory
     * looked at, and the close, which the monitor must accept for the key to stand.
     */
    private suspend fun pairOver(transport: OmronTransport, model: OmronModel): Paired {
        val session = OmronSession(transport, model)
        val key = session.pair()
        session.openMemory()
        val slots = try {
            session.register(now())
            // A monitor may keep its readings to itself in the session that pairs it. That costs
            // the pairing nothing: the first sync then tells what is new by when it was taken.
            runSuspendCatching { session.slots() }
                .onFailure { log.log("memory not read while pairing (${(it as? OmronProtocolException)?.message ?: "link"})") }
                .getOrNull()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            runSuspendCatching { session.closeMemory(failed = true) }
            throw error
        }
        if (!session.closeMemory()) throw OmronProtocolException("the monitor did not keep the pairing")
        return Paired(key, slots)
    }

    private class Paired(val key: ByteArray, val slots: List<ByteArray>?)

    private companion object {
        /** What Android takes to let a bond go before the next dial. */
        const val BOND_REMOVAL_MILLIS = 1_000L
    }

    /** The memory as the pairing found it: every reading from before, dated by its own stamp where it has one. */
    private fun keepAsFound(deviceId: String, slots: List<ByteArray>) {
        val zone = zone()
        val readAt = now().atZone(zone).toInstant()
        val readings = slots.mapNotNull { slot ->
            val record = OmronRecord.parse(slot) ?: return@mapNotNull null
            val at = OmronReading.takenAt(record.time, monitorNow = null, phoneNow = readAt, zone = zone)
            OmronReading(
                OmronReading.State.BEFORE_PAIRING,
                at?.toEpochMilli(),
                zone.rules.getOffset(at ?: readAt).totalSeconds,
                slot.toHexString(),
            )
        }
        store.putReadings(deviceId, readings)
        store.baseline(deviceId, readings.mapNotNull { it.record })
    }

    /** The row is gone already: its key and what else was kept, and a bond, had Android made one. Records in Health Connect stay. */
    override suspend fun forget(device: BleSensorDevice, deleteHistory: Boolean) {
        state.forget(device.id)
        // Its readings are no longer listened for.
        watch.listen()
        runSuspendCatching { pairingPort.removeBond(device.address) }
    }
}
