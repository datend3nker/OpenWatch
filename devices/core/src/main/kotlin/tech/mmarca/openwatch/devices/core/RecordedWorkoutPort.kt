package tech.mmarca.openwatch.devices.core

import tech.mmarca.healthcalculations.insights.ShadowReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** What an app connected over OpenLink asks of a workout a device records for it (OpenLink's `RECORD`). */
/**
 * [WATCH]: the state, once it differs from the phase the host knows, or after the device's few seconds.
 * [LAP]: the next step of the plan the workout runs, or a lap marker; only for a device that [RecordedWorkoutPort.takesLap].
 */
enum class RecordedWorkoutCommand { START, PAUSE, RESUME, STOP, STATE, WATCH, LAP }

/** Where a recorded workout stands on the device; [NONE]: the device holds none for the session. */
enum class RecordedWorkoutPhase { RECORDING, PAUSED, STOPPED, FAILED, NONE }

/**
 * A recorded workout's phase, since when by the device's clock, why it stopped or failed, or
 * `no_gps` for a running one that gets no position (null for no reason), and for a stopped one its [summary].
 */
data class RecordedWorkoutState(
    val phase: RecordedWorkoutPhase,
    val atMillis: Long,
    val reason: String? = null,
    val summary: RecordedWorkoutSummary? = null,
)

/**
 * What a stopped workout gives beyond its Health Connect session: the seconds in each heart rate
 * zone and each zone's lowest bpm, zone 1 first, Banister's TRIMP, and the heart rate's fall one and
 * two minutes after the stop. Every part optional.
 */
data class RecordedWorkoutSummary(
    val zoneSeconds: List<Int> = emptyList(),
    val zoneLowerBoundsBpm: List<Int> = emptyList(),
    val trimp: Double? = null,
    val recovery1MinBpm: Int? = null,
    val recovery2MinBpm: Int? = null,
)

/**
 * What a device measures of a running recorded workout now, in OpenLink's units (metres, decimetres a second, seconds;
 * the zone from 1). Every figure but the elapsed seconds is null where the device lacks it. Held in memory, never stored or logged.
 */
data class RecordedWorkoutLive(
    val elapsedSeconds: Int,
    val heartRateBpm: Int? = null,
    val zone: Int? = null,
    val distanceMeters: Int? = null,
    val speedDmPerSecond: Int? = null,
    val altitudeMeters: Int? = null,
    val stepIndex: Int? = null,
    val stepRemainingSeconds: Int? = null,
    val lapCount: Int? = null,
    /** A shadow training only: where the wearer stands. */
    val shadow: RecordedWorkoutShadow? = null,
)

/** The wearer's figures minus the shadow's; seconds and metres ahead are positive, a slower pace too. */
data class RecordedWorkoutShadow(
    val leadSeconds: Int,
    val leadMeters: Int,
    val paceDeltaSecPerKm: Int? = null,
    val heartRateDeltaBpm: Int? = null,
    val powerDeltaWatts: Int? = null,
)

/**
 * What an app tells a device about its wearer for one recorded workout, in OpenLink's terms: the maximum heart rate, the
 * lowest heart rate of each zone (zone 1 first), whether the device shows imperial units. Each part null or empty where the
 * app gave none. The device uses it for that workout alone; never stored or logged.
 */
data class RecordedWorkoutProfile(
    val maxHeartRateBpm: Int? = null,
    val zoneBoundsBpm: List<Int> = emptyList(),
    val imperial: Boolean? = null,
) {
    val isEmpty: Boolean get() = maxHeartRateBpm == null && zoneBoundsBpm.isEmpty() && imperial == null
}

/** The answer to a request for the live figures: the figures, or the state of a workout the device no longer runs. */
sealed interface RecordedWorkoutLiveAnswer {
    data class Figures(val live: RecordedWorkoutLive) : RecordedWorkoutLiveAnswer

    data class Over(val state: RecordedWorkoutState) : RecordedWorkoutLiveAnswer
}

/**
 * One position of the phone for a workout the device records ([RecordedWorkoutPort.phoneFixes]), heard [ageMillis] before
 * it is sent. Never stored or logged: its text form leaves the position out.
 */
data class RecordedWorkoutFix(
    val ageMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double? = null,
    val altitudeMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
) {
    override fun toString(): String = "RecordedWorkoutFix(ageMillis=$ageMillis)"
}

/**
 * A device family whose devices record a workout themselves for an app on the phone, steered from
 * the phone; the link host takes every one bound into a set and hands each device to the one that
 * claims it, so it names no family. Its reasons are OpenLink's words (`busy`, `unsupported`,
 * `stopped_on_device`, `stopped_by_client`, `no_gps`).
 */
interface RecordedWorkoutPort {

    companion object {
        /** The most positions one [phoneFixes] carries. */
        const val MAX_PHONE_FIXES = 6
    }

    fun canRecord(device: BleSensorDevice): Boolean

    /** The sports [device] can record, as Health Connect's exercise types. */
    fun exerciseTypes(device: BleSensorDevice): Set<Int>

    /** Whether [device] records a route with a workout: it has a GPS receiver, as far as the phone last heard. */
    fun recordsRoute(device: BleSensorDevice): Boolean

    /** Whether [device] answers [live] with the figures of its workout, as far as the phone last heard. */
    fun reportsLive(device: BleSensorDevice): Boolean = false

    /** Whether [device] runs a shadow training against a reference ([control]'s shadow), as far as the phone last heard. */
    fun takesShadow(device: BleSensorDevice): Boolean = false

    /** Whether [device] takes [RecordedWorkoutCommand.LAP], as far as the phone last heard. */
    fun takesLap(device: BleSensorDevice): Boolean = false

    /** Whether [device] takes the phone's positions for a workout and leaves its own GPS off meanwhile. */
    fun takesPhoneFixes(device: BleSensorDevice): Boolean = false

    /**
     * Hands [fixes], oldest first and at most [MAX_PHONE_FIXES], to the workout of [sessionId], as a background ask;
     * false when they did not arrive.
     */
    suspend fun phoneFixes(device: BleSensorDevice, sessionId: String, fixes: List<RecordedWorkoutFix>): Boolean = false

    /** Emits when [recordsRoute], [reportsLive], [takesLap] or [takesPhoneFixes] may answer otherwise than before (a device announced what it has), so what is offered is read again. */
    val routeChanges: Flow<Unit> get() = emptyFlow()

    /**
     * Sends [command] for [sessionId] ([exerciseType], Health Connect's, for a start; [known], the
     * phase the host was last told, for a watch; [goal], the wearer's goal, for a start) and returns the state after it; null when the
     * device could not be reached (or [RecordedWorkoutCommand.LAP] is not taken). A [background] ask (a watch of the state) lets every other
     * request on the device's link go first. [profile], the wearer's maximum heart rate, zone bounds and units, goes with a
     * start, for that workout only, and only to a device that announced it takes one, as [shadow], the reference of a shadow training, does.
     */
    suspend fun control(
        device: BleSensorDevice,
        command: RecordedWorkoutCommand,
        sessionId: String,
        exerciseType: Int = 0,
        background: Boolean = false,
        known: RecordedWorkoutPhase? = null,
        goal: String? = null,
        profile: RecordedWorkoutProfile? = null,
        shadow: ShadowReference? = null,
    ): RecordedWorkoutState?

    /**
     * The live figures of the workout of [sessionId], at once, as a background ask that lets every other request on the
     * device's link go first; null when the device could not be reached or does not [reportsLive].
     */
    suspend fun live(device: BleSensorDevice, sessionId: String): RecordedWorkoutLiveAnswer? = null
}
