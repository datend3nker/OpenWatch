package tech.mmarca.openwatch.devices.blestandard

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.DeviceStateRepository
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.DeviceLog
import tech.mmarca.openwatch.devices.core.DevicePairing
import tech.mmarca.openwatch.devices.core.DevicePairingResult
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.PairingFailure
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.devices.core.pairing.WatchPairingPort
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorCapability
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The devices that speak a Bluetooth SIG standard health profile, as one family: a sensor (a heart
 * rate strap, a bike's speed, cadence or power sensor, a foot pod), a blood pressure monitor, a
 * weight scale and a glucose meter, each by the service it advertises. All pair through the app's
 * add flow.
 *
 * A sensor needs no bond (its profiles ask for none) and no association, since it is read only
 * while someone collects its stream; its registry row is a sensor with the capabilities of the
 * profiles its GATT table has, looked up once at pairing ([LiveProfile]). The others hand over
 * what they measured when they wake, so they are bonded (their profiles require it) and
 * associated, which is how Android tells the app one is in range ([MeasurementCollector]); one is
 * read once at pairing, while it is awake.
 */
@Singleton
class StandardDeviceFamily @Inject constructor(
    private val registry: DeviceRegistry,
    private val state: DeviceStateRepository,
    private val sensors: LiveSensorStream,
    private val pairingPort: WatchPairingPort,
    private val collector: MeasurementCollector,
    private val radio: ProfileRadio,
) : DeviceFamily, DevicePairing {

    private val log = DeviceLog("BleStandard")

    override val id: String = StandardProfiles.FAMILY_ID

    override fun owns(device: BleSensorDevice): Boolean = device.integration == StandardProfiles.INTEGRATION

    override fun features(device: BleSensorDevice): Set<DeviceFeature> =
        if (device.isStandardSensor) LiveProfile.features(device.capabilities) else emptySet()

    override fun liveReadings(device: BleSensorDevice): Flow<LiveReading> = sensors.readings(device)

    override val connections: Flow<Map<String, Boolean>> = sensors.connections

    override val pairing: DevicePairing = this

    override val scanServiceUuids: Set<String> =
        (LiveProfile.entries.map { it.service } + PushProfile.entries.map { it.service }).mapTo(linkedSetOf()) { it.toString() }

    /**
     * The kind a device's advertised services make it: a glucose meter, a blood pressure monitor
     * or a scale first, since a device that measures one of those may also stream a heart rate.
     */
    override fun claim(device: BleDiscoveredDevice): BleDeviceKind? {
        val advertised = device.advertisedServiceUuids
        return CLAIM_ORDER.firstOrNull { it.service.toString() in advertised }?.kind
            ?: BleDeviceKind.SENSOR.takeIf { LiveProfile.capabilitiesOf(advertised).isNotEmpty() }
    }

    override suspend fun pair(device: BleDiscoveredDevice, displayName: String): DevicePairingResult {
        val kind = claim(device) ?: return DevicePairingResult.Failed(PairingFailure.UNREACHABLE)
        if (kind == BleDeviceKind.SENSOR) {
            val capabilities = LiveProfile.capabilitiesOf(device.advertisedServiceUuids) + offeredCapabilities(device.address)
            return DevicePairingResult.Paired(register(device, displayName, kind, capabilities).id)
        }
        val bond = pairingPort.bond(device.address)
        when (bond) {
            WatchBondResult.REFUSED -> return DevicePairingResult.Failed(PairingFailure.BOND_REFUSED)
            WatchBondResult.UNREACHABLE -> return DevicePairingResult.Failed(PairingFailure.UNREACHABLE)
            WatchBondResult.ALREADY_BONDED, WatchBondResult.BONDED -> Unit
        }
        if (!pairingPort.associateCompanion(address = device.address, displayName = displayName)) {
            // Nothing is kept of a pairing that does not finish: the bond goes if this made it.
            if (bond == WatchBondResult.BONDED) runSuspendCatching { pairingPort.removeBond(device.address) }
            return DevicePairingResult.Failed(PairingFailure.NOT_ASSOCIATED)
        }
        val row = register(device, displayName, kind, emptySet())
        // Awake now, and holding what it measured before it was paired.
        collector.collect(row)
        return DevicePairingResult.Paired(row.id)
    }

    /** The row is gone already: its stream, what it kept, and the association and bond the pairing made. Records in Health Connect stay. */
    override suspend fun forget(device: BleSensorDevice, deleteHistory: Boolean) {
        sensors.forget(device.id)
        state.forget(device.id)
        if (PushProfile.of(device) != null) {
            runSuspendCatching { pairingPort.disassociateCompanion(device.address) }
            runSuspendCatching { pairingPort.removeBond(device.address) }
        }
    }

    /**
     * The capabilities of the profiles a sensor's GATT table has, beyond those it advertises (a
     * power meter may also be a speed sensor, a strap a foot pod). None when it cannot be reached
     * in time: what it advertises is enough to pair it.
     */
    private suspend fun offeredCapabilities(address: String): Set<BleSensorCapability> =
        try {
            withTimeoutOrNull(PROBE_TIMEOUT_MILLIS) {
                radio.withLink(address, RadioLeaseOwner.PROBE) { link ->
                    LiveProfile.entries.filter { link.has(it.service, it.measurement) }.flatMapTo(linkedSetOf()) { it.capabilities }
                }
            }.orEmpty()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log.log("sensor probe failed: ${error::class.simpleName}")
            emptySet()
        }

    private fun register(
        device: BleDiscoveredDevice,
        displayName: String,
        kind: BleDeviceKind,
        capabilities: Set<BleSensorCapability>,
    ): BleSensorDevice =
        registry.addDevice(
            displayName = displayName,
            address = device.address,
            bluetoothName = device.name,
            capabilities = capabilities,
            kind = kind,
            integration = StandardProfiles.INTEGRATION,
        )

    private companion object {
        val CLAIM_ORDER = listOf(PushProfile.GLUCOSE, PushProfile.BLOOD_PRESSURE, PushProfile.WEIGHT)

        /** A sensor answers in a few seconds when it is near and awake. */
        const val PROBE_TIMEOUT_MILLIS = 15_000L
    }
}
