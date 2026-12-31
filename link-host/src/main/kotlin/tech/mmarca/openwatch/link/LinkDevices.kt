package tech.mmarca.openwatch.link

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import tech.mmarca.openlink.OpenLinkConnection
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openlink.OpenLinkDeviceKind
import tech.mmarca.openlink.OpenLinkIntegration
import tech.mmarca.openlink.OpenLinkRecordingFeature
import tech.mmarca.openlink.OpenLinkSampleType
import tech.mmarca.openlink.OpenLinkSyncResult
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.data.repository.BleDeviceRepository
import tech.mmarca.openwatch.data.repository.OpenWatchPreferences
import tech.mmarca.openwatch.devices.core.DeviceFamilies
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPort
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncController
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.SkipReason
import tech.mmarca.openwatch.devices.core.sync.SyncAttempt
import tech.mmarca.openwatch.devices.core.sync.SyncFailure
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.healthcalculations.model.cyclingExercises
import tech.mmarca.healthcalculations.model.stepBasedExercises

/**
 * The paired devices as OpenLink shows them: every registered device a family owns, with what
 * the family says they can do and whether their link is up, and the sync state. Each goes by
 * its registry id, which says nothing about the device. Kept as a StateFlow so the binder
 * thread reads it from memory.
 */
@Singleton
class LinkDevices @Inject constructor(
    deviceRepository: BleDeviceRepository,
    syncController: DeviceSyncController,
    families: DeviceFamilies,
    recordedWorkouts: Set<@JvmSuppressWildcards RecordedWorkoutPort>,
    preferences: OpenWatchPreferences,
    @ApplicationScope appScope: CoroutineScope,
) {
    private val scope = appScope

    val devices: StateFlow<List<OpenLinkDevice>> = combine(
        deviceRepository.devicesFlow,
        syncController.state,
        families.connections,
        // What a device announced last (its GPS receiver) is read inside; it is read again when that changes.
        recordedWorkouts.map { it.routeChanges }.merge().onStart { emit(Unit) },
        preferences.phoneGpsForWatchFlow,
    ) { registered, sync, connections, _, phoneGps ->
        linkDevices(
            registered, sync.syncingDeviceIds, families, connections, sync.attempts,
            recordedExerciseTypes = { device -> recordedWorkouts.firstOrNull { it.canRecord(device) }?.exerciseTypes(device).orEmpty() },
            recordsRoute = { device -> recordedWorkouts.firstOrNull { it.canRecord(device) }?.recordsRoute(device) == true },
            reportsLive = { device -> recordedWorkouts.firstOrNull { it.canRecord(device) }?.reportsLive(device) == true },
            takesLap = { device -> recordedWorkouts.firstOrNull { it.canRecord(device) }?.takesLap(device) == true },
            takesPhoneGps = { device -> phoneGps && recordedWorkouts.firstOrNull { it.canRecord(device) }?.takesPhoneFixes(device) == true },
            takesShadow = { device -> recordedWorkouts.firstOrNull { it.canRecord(device) }?.takesShadow(device) == true },
        )
    }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, emptyList())
}

/** Pure, for the tests: what OpenLink shows of OpenWatch's devices. */
internal fun linkDevices(
    registered: List<BleSensorDevice>,
    syncingDeviceIds: Set<String>,
    families: DeviceFamilies,
    connections: Map<String, Boolean>,
    attempts: Map<String, SyncAttempt> = emptyMap(),
    /** The sports [device] records a workout of for an app (`RECORD`); empty where it records none. */
    recordedExerciseTypes: (BleSensorDevice) -> Set<Int> = { emptySet() },
    /** Whether [device] records a route with such a workout (it has a GPS receiver). */
    recordsRoute: (BleSensorDevice) -> Boolean = { false },
    /** Whether [device] answers with the live figures of such a workout (OpenLink's `LIVE_METRICS`). */
    reportsLive: (BleSensorDevice) -> Boolean = { false },
    /** Whether [device] takes a lap or a next step (OpenLink's `LAP`). */
    takesLap: (BleSensorDevice) -> Boolean = { false },
    /** Whether [device] takes the phone's positions and the user switched that on (OpenLink's `PHONE_GPS`). */
    takesPhoneGps: (BleSensorDevice) -> Boolean = { false },
    /** Whether [device] runs a shadow training (OpenLink's `SHADOW`). */
    takesShadow: (BleSensorDevice) -> Boolean = { false },
): List<OpenLinkDevice> =
    registered.mapNotNull { device ->
        val family = families.of(device) ?: return@mapNotNull null
        val features = family.features(device)
        OpenLinkDevice(
            id = device.id,
            displayName = device.displayName,
            // Open sets: a new family or kind goes by its own persisted name, and a client on
            // an older library leaves it out.
            kind = OpenLinkDeviceKind(device.kind.storageName),
            integration = OpenLinkIntegration(family.id),
            connection = when (connections[device.id]) {
                true -> OpenLinkConnection.CONNECTED
                false -> OpenLinkConnection.DISCONNECTED
                null -> OpenLinkConnection.UNKNOWN
            },
            batteryPercent = device.batteryPercent,
            batteryUpdatedAtMillis = device.batteryUpdatedAt?.toEpochMilli(),
            lastSyncedAtMillis = device.lastSyncedAt?.toEpochMilli(),
            syncing = device.id in syncingDeviceIds,
            supportsSync = DeviceFeature.SYNC in features,
            // A recording keeps a device's live readings flowing: one that streams none
            // (a scale, a cuff, a meter) has nothing to record.
            supportsRecording = liveSampleTypes(features).isNotEmpty(),
            liveSampleTypes = liveSampleTypes(features),
            // Earbuds whose own app writes each heart rate, a strap whose minutes this app writes:
            // the client shows them and writes no copy.
            storedLiveSampleTypes = if (STORED_HEART_RATE.any { it in features }) setOf(OpenLinkSampleType.HEART_RATE) else emptySet(),
            recordingFeatures = if (recordedExerciseTypes(device).isEmpty()) {
                emptySet()
            } else {
                // What a watch app announced is read again when it changes; one from before announces none of the last three.
                buildSet {
                    addAll(RECORDED_WORKOUT_FEATURES)
                    if (recordsRoute(device)) add(OpenLinkRecordingFeature.GPS)
                    if (reportsLive(device)) {
                        add(OpenLinkRecordingFeature.LIVE_METRICS)
                        // The phone takes over only from a watch that reports live figures (the fallback).
                        add(OpenLinkRecordingFeature.PHONE_SEGMENTS)
                    }
                    if (takesPhoneGps(device)) add(OpenLinkRecordingFeature.PHONE_GPS)
                    if (takesLap(device)) add(OpenLinkRecordingFeature.LAP)
                    // A shadow is placed by the route, so only a watch that records one takes it.
                    if (takesShadow(device) && recordsRoute(device)) add(OpenLinkRecordingFeature.SHADOW)
                }
            },
            exerciseTypes = recordedExerciseTypes(device),
            lastSyncResult = attempts[device.id]?.result?.let(::linkSyncResult),
            lastSyncAttemptAtMillis = attempts[device.id]?.atMillis,
        )
    }

/**
 * How a sync ended, as OpenLink names it: a missing grant, also for a series a missing grant left
 * out, is [OpenLinkSyncResult.PERMISSION_MISSING]; a device out of reach [OpenLinkSyncResult.DISCONNECTED];
 * a sync that stopped before its end, whether the link was lost or the system ended the job,
 * [OpenLinkSyncResult.INTERRUPTED]. A run that stopped at its budget with data left on the device
 * ([DeviceSyncResult.Succeeded.moreRemains]) is [OpenLinkSyncResult.SUCCEEDED]: what it was asked
 * to fetch is in, and the rest follows with the next run.
 */
internal fun linkSyncResult(result: DeviceSyncResult): OpenLinkSyncResult = when (result) {
    is DeviceSyncResult.Succeeded ->
        if (result.skipped.any { it.reason == SkipReason.PERMISSION }) OpenLinkSyncResult.PERMISSION_MISSING else OpenLinkSyncResult.SUCCEEDED
    is DeviceSyncResult.Failed -> when (result.failure) {
        SyncFailure.HealthConnectPermission, SyncFailure.BluetoothPermission -> OpenLinkSyncResult.PERMISSION_MISSING
        SyncFailure.Unreachable, SyncFailure.BluetoothOff -> OpenLinkSyncResult.DISCONNECTED
        SyncFailure.Interrupted -> OpenLinkSyncResult.INTERRUPTED
        else -> OpenLinkSyncResult.FAILED
    }
}

private val RECORDED_WORKOUT_FEATURES = setOf(OpenLinkRecordingFeature.HEART_RATE, OpenLinkRecordingFeature.PAUSE, OpenLinkRecordingFeature.AUTO_PAUSE)

/**
 * Whether every reading the device streams is for another kind of workout than [exerciseType]: a
 * heart rate or steps are for any workout, a bike's figures for a ride, a run's for a workout on
 * foot. A device that names none is not.
 */
internal fun OpenLinkDevice.streamsOnlyForOtherWorkouts(exerciseType: Int): Boolean = liveSampleTypes.isNotEmpty() && liveSampleTypes.none { type ->
    when (type) {
        OpenLinkSampleType.HEART_RATE, OpenLinkSampleType.STEPS -> true
        OpenLinkSampleType.POWER,
        OpenLinkSampleType.CYCLING_CADENCE,
        OpenLinkSampleType.CYCLING_SPEED,
        OpenLinkSampleType.CYCLING_DISTANCE,
        -> exerciseType in cyclingExercises
        OpenLinkSampleType.CADENCE, OpenLinkSampleType.RUNNING_SPEED -> exerciseType in stepBasedExercises
    }
}

/** The sample types a device with [features] streams. */
internal fun liveSampleTypes(features: Set<DeviceFeature>): Set<OpenLinkSampleType> =
    LIVE_SAMPLE_TYPES.filterKeys { it in features }.values.flatMapTo(linkedSetOf()) { it }

private val LIVE_SAMPLE_TYPES: Map<DeviceFeature, Set<OpenLinkSampleType>> = mapOf(
    DeviceFeature.LIVE_HEART_RATE to setOf(OpenLinkSampleType.HEART_RATE),
    DeviceFeature.LIVE_STEPS to setOf(OpenLinkSampleType.STEPS),
    DeviceFeature.LIVE_CADENCE to setOf(OpenLinkSampleType.CADENCE),
    DeviceFeature.LIVE_RUNNING_SPEED to setOf(OpenLinkSampleType.RUNNING_SPEED),
    DeviceFeature.LIVE_POWER to setOf(OpenLinkSampleType.POWER),
    DeviceFeature.LIVE_CYCLING_CADENCE to setOf(OpenLinkSampleType.CYCLING_CADENCE),
    DeviceFeature.LIVE_CYCLING_SPEED to setOf(OpenLinkSampleType.CYCLING_SPEED, OpenLinkSampleType.CYCLING_DISTANCE),
)

private val STORED_HEART_RATE = setOf(DeviceFeature.LIVE_HEART_RATE_STORED, DeviceFeature.LIVE_HEART_RATE_WRITTEN)
