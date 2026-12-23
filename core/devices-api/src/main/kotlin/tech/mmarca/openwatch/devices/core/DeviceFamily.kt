package tech.mmarca.openwatch.devices.core

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** What a registered device can do: asked of its family, never decided by naming a vendor. */
enum class DeviceFeature {
    /** Pulled and written to Health Connect on a tap and over OpenLink. */
    SYNC,

    /**
     * Synced on a schedule the user picks, too: a device that must be asked for what it holds.
     * Not one that says itself when it holds something new, and is synced then.
     */
    SCHEDULED_SYNC,

    /** Made to ring or vibrate from the phone. */
    FIND,

    /** Streams heart rate as it is measured. */
    LIVE_HEART_RATE,

    /**
     * Its live heart rate is in Health Connect already, written by another app as it is measured
     * (earbuds whose own app writes each reading): an app over OpenLink shows it and writes no copy.
     */
    LIVE_HEART_RATE_STORED,

    /**
     * Its live heart rate goes to Health Connect from this app as it is measured (a strap): an app
     * over OpenLink shows it and writes no copy. Unlike [LIVE_HEART_RATE_STORED], nothing of it is
     * read back out of Health Connect.
     */
    LIVE_HEART_RATE_WRITTEN,

    /** Streams the day's steps as they are counted. */
    LIVE_STEPS,

    /**
     * Streams a run's cadence, steps a minute: a foot pod, or a band while a workout another app
     * records is shown on it ([SHOWS_RECORDING]).
     */
    LIVE_CADENCE,

    /** Streams a run's speed (a foot pod). */
    LIVE_RUNNING_SPEED,

    /** Streams a bike's power (a power meter). */
    LIVE_POWER,

    /** Streams a crank's cadence, revolutions a minute (a cadence sensor, a power meter). */
    LIVE_CYCLING_CADENCE,

    /** Streams a wheel's speed and the distance it turns (a speed sensor). */
    LIVE_CYCLING_SPEED,

    /** Shows a workout another app records, as it goes ([DeviceFamily.showRecording]). */
    SHOWS_RECORDING,
}

/** Whether a workout another app records is running, paused or over, as that app says. */
enum class RecordingPhase { RUNNING, PAUSED, STOPPED }

/**
 * Where a workout another app records stands at [atMillis] (OpenLink's recording progress): the
 * time recorded, pauses left out, and what else it measures; a figure it does not is null.
 */
data class RecordingProgress(
    val atMillis: Long,
    val phase: RecordingPhase,
    val elapsedSeconds: Long,
    val distanceMetres: Double? = null,
    val speedMetresPerSecond: Double? = null,
    val averageSpeedMetresPerSecond: Double? = null,
    val maxSpeedMetresPerSecond: Double? = null,
    val activeKcal: Double? = null,
    val totalKcal: Double? = null,
    val ascentMetres: Double? = null,
    val descentMetres: Double? = null,
)

/**
 * A workout another app records, for a device to show: its Health Connect exercise type, when it
 * began, and its [progress] as it comes, about once a second, until it says it ended.
 */
class ShownRecording(val exerciseType: Int, val startedAtMillis: Long, val progress: Flow<RecordingProgress>)

/** What a live reading measures, and in what unit. */
enum class LiveReadingKind {
    /** Beats a minute. */
    HEART_RATE,

    /** Steps. */
    STEPS,

    /** A run's cadence: steps a minute. */
    CADENCE,

    /** A run's speed: metres a second. */
    RUNNING_SPEED,

    /** Watts. */
    POWER,

    /** A crank's cadence: revolutions a minute. */
    CYCLING_CADENCE,

    /** A wheel's speed: metres a second. */
    CYCLING_SPEED,

    /** The metres a wheel turned since the device's previous reading of this kind. */
    CYCLING_DISTANCE,
}

/** One reading as a device measured it, at [atMillis]. */
data class LiveReading(val kind: LiveReadingKind, val atMillis: Long, val value: Double)

/**
 * One family of devices, as the rest of the app sees it: which registered devices are its own,
 * what they can do, and how the app lets one go. Each binds itself into [DeviceFamilies] by [id]
 * in its own Hilt module; a new family is a module and that binding.
 */
interface DeviceFamily {

    /** The family's persisted name: the devices' `integration`. */
    val id: String

    fun owns(device: BleSensorDevice): Boolean

    fun features(device: BleSensorDevice): Set<DeviceFeature>

    /** [device]'s readings as they are measured, while collected; the kinds its LIVE features name. */
    fun liveReadings(device: BleSensorDevice): Flow<LiveReading> = emptyFlow()

    /**
     * Shows [recording] on [device] while it goes ([DeviceFeature.SHOWS_RECORDING]): a band that
     * displays a phone's workout. Returns once the recording says it ended; cancelled first (the
     * app stopped its session, or went), the device is told it ended. Does nothing for a device
     * that shows none, or a workout it cannot show.
     */
    suspend fun showRecording(device: BleSensorDevice, recording: ShownRecording) = Unit

    /**
     * The Health Connect grants [device]'s live readings need that the app does not hold now, for
     * a family that reads them from Health Connect; the device screen asks for them. Empty for the
     * rest.
     */
    suspend fun missingLiveGrants(device: BleSensorDevice): Set<String> = emptySet()

    /** Whether each of the family's devices has its link up now, by device id; absent is not known. */
    val connections: Flow<Map<String, Boolean>> get() = flowOf(emptyMap())

    /**
     * How the app's add-a-device flow finds and pairs the family's devices; null for a family
     * with a flow of its own (the watches, the S400 scale). A family that declares one has its
     * devices listed, and opened, by the app's generic device screens.
     */
    val pairing: DevicePairing? get() = null

    /** Whether removing [device] can also delete history the family keeps on the phone. */
    fun offersHistoryDeletion(device: BleSensorDevice): Boolean = false

    /**
     * Lets go of what the family holds for [device] once its registry row is gone: its state,
     * keys, the system's bond or association, and with [deleteHistory] the history
     * [offersHistoryDeletion] named. Best effort: nothing here is thrown.
     */
    suspend fun forget(device: BleSensorDevice, deleteHistory: Boolean)
}

/** Every [DeviceFamily] the app knows, by id. */
@Singleton
class DeviceFamilies @Inject constructor(
    private val byId: Map<String, @JvmSuppressWildcards DeviceFamily>,
) {
    init {
        byId.forEach { (key, family) -> require(key == family.id) { "the family bound as $key calls itself ${family.id}" } }
    }

    /** The family that owns [device]; null for a plain sensor or a family this version does not know. */
    fun of(device: BleSensorDevice): DeviceFamily? = byId.values.firstOrNull { it.owns(device) }

    fun features(device: BleSensorDevice): Set<DeviceFeature> = of(device)?.features(device).orEmpty()

    /** The families the app's add-a-device flow pairs, each with its [DeviceFamily.pairing]. */
    val pairing: Map<String, DevicePairing> =
        byId.mapNotNull { (key, family) -> family.pairing?.let { key to it } }.toMap()

    /** Every family's [DeviceFamily.connections], in one map by device id. */
    val connections: Flow<Map<String, Boolean>> =
        combine(byId.values.map { it.connections }) { maps -> maps.fold(emptyMap()) { all, map -> all + map } }

    fun offersHistoryDeletion(device: BleSensorDevice): Boolean = of(device)?.offersHistoryDeletion(device) == true

    suspend fun forget(device: BleSensorDevice, deleteHistory: Boolean) {
        of(device)?.forget(device, deleteHistory)
    }
}
