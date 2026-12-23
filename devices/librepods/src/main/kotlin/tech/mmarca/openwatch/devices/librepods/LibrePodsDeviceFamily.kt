package tech.mmarca.openwatch.devices.librepods

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.DevicePairing
import tech.mmarca.openwatch.devices.core.DevicePairingResult
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.PairingFailure
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * AirPods and Beats through LibrePods, as one family: a pair of earbuds whose heart rate streams
 * live, read back from what LibrePods writes to Health Connect ([LibrePodsHeartRate]), and is
 * marked as stored there already, so an app over OpenLink shows it and writes no copy.
 *
 * The earbuds pair through the app's add flow: a bond Android already holds (they are paired for
 * audio) that lists the service LibrePods reaches them on. Adding them makes no bond and no
 * association; their row only names them. LibrePods' records do not say which earbuds measured
 * them, so every pair added reads the same records.
 */
@Singleton
class LibrePodsDeviceFamily @Inject constructor(
    private val registry: DeviceRegistry,
    private val heartRate: LibrePodsHeartRate,
    private val app: LibrePodsApp,
) : DeviceFamily, DevicePairing {

    override val id: String = LibrePods.FAMILY_ID

    override fun owns(device: BleSensorDevice): Boolean = device.integration == LibrePods.INTEGRATION

    override fun features(device: BleSensorDevice): Set<DeviceFeature> =
        setOf(DeviceFeature.LIVE_HEART_RATE, DeviceFeature.LIVE_HEART_RATE_STORED)

    override fun liveReadings(device: BleSensorDevice): Flow<LiveReading> = heartRate.readings(device)

    override suspend fun missingLiveGrants(device: BleSensorDevice): Set<String> = heartRate.missingGrants()

    override val pairing: DevicePairing = this

    /** None: the earbuds are found among the bonds, by the services their bond lists. */
    override val scanServiceUuids: Set<String> = emptySet()

    override fun claim(device: BleDiscoveredDevice): BleDeviceKind? = LibrePods.EARBUDS.takeIf { LibrePods.isEarbuds(device) }

    override suspend fun pair(device: BleDiscoveredDevice, displayName: String): DevicePairingResult {
        if (claim(device) == null) return DevicePairingResult.Failed(PairingFailure.UNREACHABLE)
        if (!app.isInstalled()) return DevicePairingResult.Failed(PairingFailure.APP_MISSING)
        val row = registry.addDevice(
            displayName = displayName,
            address = device.address,
            bluetoothName = device.name,
            // No GATT capability: nothing connects to the earbuds.
            capabilities = emptySet(),
            kind = LibrePods.EARBUDS,
            integration = LibrePods.INTEGRATION,
        )
        return DevicePairingResult.Paired(row.id)
    }

    /** The row is gone already: its stream. The earbuds' bond is Android's, for audio and for LibrePods, and stays. */
    override suspend fun forget(device: BleSensorDevice, deleteHistory: Boolean) {
        heartRate.forget(device.id)
    }
}
