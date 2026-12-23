package tech.mmarca.openwatch.devices.huawei

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.merge
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.data.repository.contract.DeviceStateRepository
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.ShownRecording
import tech.mmarca.openwatch.devices.core.pairing.WatchPairingPort
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The Huawei bands and watches of the plain Huawei protocol, as one family. A band is paired in
 * the add-a-watch flow ([OnboardHuaweiWatchUseCase]) and synced on a tap, on the schedule and over
 * OpenLink ([HuaweiSyncService]); one that streams its heart rate gives it to an app's recording
 * over OpenLink ([HuaweiLiveHeartRateStream]).
 */
@Singleton
class HuaweiDeviceFamily @Inject constructor(
    private val state: DeviceStateRepository,
    private val pairingPort: WatchPairingPort,
    private val held: HuaweiHeldLinks,
    private val store: HuaweiStore,
    private val liveHeartRate: HuaweiLiveHeartRateStream,
    private val linkedWorkouts: HuaweiLinkedWorkoutRunner,
) : DeviceFamily {

    override val id: String = HuaweiWatches.FAMILY_ID

    override fun owns(device: BleSensorDevice): Boolean = device.integration == HuaweiWatches.INTEGRATION

    override fun features(device: BleSensorDevice): Set<DeviceFeature> = buildSet {
        add(DeviceFeature.SYNC)
        add(DeviceFeature.SCHEDULED_SYNC)
        if (HuaweiLiveHeartRate.available(store.capabilities(device.id))) add(DeviceFeature.LIVE_HEART_RATE)
        if (linkedWorkouts.shows(device)) {
            add(DeviceFeature.SHOWS_RECORDING)
            add(DeviceFeature.LIVE_CADENCE)
        }
    }

    /** A run, walk or ride another app records, shown on the band as it goes ([HuaweiLinkedWorkoutRunner]). */
    override suspend fun showRecording(device: BleSensorDevice, recording: ShownRecording) = linkedWorkouts.show(device, recording)

    /** The band's heart rate as it measures it, over the held link, while collected (an app's recording over OpenLink), and its cadence while it shows that app's workout. */
    override fun liveReadings(device: BleSensorDevice): Flow<LiveReading> =
        merge(liveHeartRate.readings(device.id), linkedWorkouts.cadence(device.id))

    /** Up while a link is held open to the band. */
    override val connections: Flow<Map<String, Boolean>> = held.connected

    /**
     * The row is gone already: its key and what else was kept, and the association. The Android
     * bond stays, as the wearer may have made it in Android's settings; the band keeps the
     * pairing until it is reset. Records in Health Connect stay.
     */
    override suspend fun forget(device: BleSensorDevice, deleteHistory: Boolean) {
        state.forget(device.id)
        runSuspendCatching { pairingPort.disassociateCompanion(device.address) }
    }
}
