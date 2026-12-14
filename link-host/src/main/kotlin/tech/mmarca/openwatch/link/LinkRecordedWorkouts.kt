package tech.mmarca.openwatch.link

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkRecordingState
import tech.mmarca.openlink.OpenLinkWorkoutSummary
import tech.mmarca.openlink.host.OpenLinkHost
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.data.repository.BleDeviceRepository
import tech.mmarca.openwatch.devices.core.RecordedWorkoutCommand
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPort
import tech.mmarca.openwatch.devices.core.RecordedWorkoutState
import tech.mmarca.openwatch.devices.core.RecordedWorkoutSummary
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncController
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * Workouts a device records for another app (OpenLink's `RECORD` mode), through the family that
 * claims the device ([RecordedWorkoutPort]: today a Wear OS watch's own workout), started, paused,
 * resumed and stopped from here. The watch never speaks first, so while one runs the phone watches
 * its state on the link, one ask after the other ([poll]), each a background request that lets a
 * sync go first: a pause or stop on the wrist reaches the app as it happens. Once it ends, a sync of the device writes it to Health
 * Connect, as for a workout started on the watch. A device no port claims cannot be told to record
 * one: `FAILED`, `unsupported`.
 *
 * Every report names its owner, as the OpenLink host library asks; the library holds the rules
 * that need no device (owner, repeats, order), so every command is handed on here once. A start
 * for a session another app holds here is refused as `busy`.
 *
 * The sessions are kept ([Kept]), as the library keeps its own: after a restart of this process
 * each is taken up again and watched, so the app's stop still reaches the watch. A start or a stop
 * the watch could not be reached for ends the session for the app, and the stop is sent after it
 * ([stopLater]) until the watch answers, so no workout records on with nobody to stop it.
 */
@Singleton
class LinkRecordedWorkouts internal constructor(
    private val watch: Watch,
    private val publish: (OpenLinkRecordingState, String) -> Unit,
    private val syncAfter: (deviceId: String) -> Unit,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pollMillis: Long = POLL_MILLIS,
    private val kept: Kept = Kept.InMemory(),
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        deviceRepository: BleDeviceRepository,
        ports: Set<@JvmSuppressWildcards RecordedWorkoutPort>,
        syncController: DeviceSyncController,
        host: Lazy<OpenLinkHost>,
        @ApplicationScope appScope: CoroutineScope,
    ) : this(
        watch = object : Watch {
            override fun device(deviceId: String): BleSensorDevice? = deviceRepository.devices.firstOrNull { it.id == deviceId }
            override fun canRecord(device: BleSensorDevice): Boolean = ports.any { it.canRecord(device) }
            override suspend fun control(
                device: BleSensorDevice,
                command: RecordedWorkoutCommand,
                sessionId: String,
                exerciseType: Int,
                background: Boolean,
                known: RecordedWorkoutPhase?,
                goal: String?,
            ): RecordedWorkoutState? = ports.firstOrNull { it.canRecord(device) }?.control(device, command, sessionId, exerciseType, background, known, goal)
        },
        // A client that went away while it was told cannot be told otherwise.
        publish = { state, owner -> runCatching { host.get().publishRecordingState(state, owner) } },
        syncAfter = { deviceId -> syncController.syncDevice(deviceId) },
        scope = appScope,
        kept = Kept.InPreferences(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)),
    )

    /** A recorded workout as it is kept over a restart: whose it is, on which device, of which sport, with which goal. */
    internal data class Session(val owner: String, val deviceId: String, val exerciseType: Int, val goal: String? = null)

    /** The recorded workouts held now, by session id, where a restart of the process finds them. */
    internal interface Kept {
        fun all(): Map<String, Session>

        fun put(sessionId: String, session: Session)

        fun remove(sessionId: String)

        class InMemory : Kept {
            private val sessions = mutableMapOf<String, Session>()

            @Synchronized
            override fun all(): Map<String, Session> = sessions.toMap()

            @Synchronized
            override fun put(sessionId: String, session: Session) {
                sessions[sessionId] = session
            }

            @Synchronized
            override fun remove(sessionId: String) {
                sessions.remove(sessionId)
            }
        }

        /**
         * One entry a session: `<exerciseType>` `<owner>` `<deviceId>` and, for a workout with one, `<goal>`, a line
         * each; a package name, a device id and a goal hold no line break.
         */
        class InPreferences(private val prefs: SharedPreferences) : Kept {
            override fun all(): Map<String, Session> = prefs.all.mapNotNull { (key, value) ->
                val fields = (value as? String)?.split('\n', limit = FIELDS + 1) ?: return@mapNotNull null
                val type = fields.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
                if (fields.size !in FIELDS..FIELDS + 1) return@mapNotNull null
                val goal = fields.getOrNull(FIELDS)?.takeIf(OpenLinkRecordingRequest::isGoal)
                key to Session(owner = fields[1], deviceId = fields[2], exerciseType = type, goal = goal)
            }.toMap()

            override fun put(sessionId: String, session: Session) = prefs.edit {
                putString(sessionId, listOfNotNull(session.exerciseType, session.owner, session.deviceId, session.goal).joinToString("\n"))
            }

            override fun remove(sessionId: String) = prefs.edit { remove(sessionId) }

            private companion object {
                const val FIELDS = 3
            }
        }
    }

    /** The devices, for the tests. */
    internal interface Watch {
        fun device(deviceId: String): BleSensorDevice?

        fun canRecord(device: BleSensorDevice): Boolean

        /** Null: the device could not be reached. */
        suspend fun control(
            device: BleSensorDevice,
            command: RecordedWorkoutCommand,
            sessionId: String,
            exerciseType: Int,
            background: Boolean,
            known: RecordedWorkoutPhase? = null,
            goal: String? = null,
        ): RecordedWorkoutState?
    }

    private class Workout(val owner: String, val device: BleSensorDevice, val exerciseType: Int, val goal: String? = null) {
        val lock = Mutex()
        var poll: Job? = null
        var last: RecordedWorkoutPhase? = null

        /** Bumped each time [report] answers an explicit command: how stale a [poll]'s own ask was. */
        var generation = 0
    }

    private val workouts = mutableMapOf<String, Workout>()

    private val _activity = MutableStateFlow<Map<String, LinkSessionActivity>>(emptyMap())

    /** Each recorded workout's watch, by session id, for the notification. */
    val activity: StateFlow<Map<String, LinkSessionActivity>> = _activity.asStateFlow()

    init {
        // What a restart of the process left running on a watch is watched again; off the caller's thread, since the registry may still be loading.
        scope.launch { kept.all().keys.forEach { held(it) } }
    }

    /** Whether [sessionId] is a workout recorded here, one kept from before a restart included. */
    fun holds(sessionId: String): Boolean = held(sessionId) != null

    /**
     * The workout of [sessionId]: the one held, or the one kept from before a restart, which is
     * taken up again here and watched ([poll] tells its owner where it stands). One whose device is
     * gone is forgotten.
     */
    @Synchronized
    private fun held(sessionId: String): Workout? {
        workouts[sessionId]?.let { return it }
        val session = kept.all()[sessionId] ?: return null
        val device = watch.device(session.deviceId)?.takeIf(watch::canRecord)
        if (device == null) {
            kept.remove(sessionId)
            return null
        }
        val workout = Workout(session.owner, device, session.exerciseType, session.goal)
        workouts[sessionId] = workout
        showActive(sessionId, device)
        workout.poll = scope.launch { poll(sessionId, workout) }
        return workout
    }

    private fun showActive(sessionId: String, device: BleSensorDevice) = _activity.update {
        it + (sessionId to LinkSessionActivity(sessionId, listOf(LinkSessionDevice(device.id, device.displayName, streaming = true)), recorded = true))
    }

    @Synchronized
    fun start(request: OpenLinkRecordingRequest, owner: String) {
        val sessionId = request.sessionId
        val deviceId = request.deviceId.orEmpty()
        val device = watch.device(deviceId)
        if (device == null) return publish(failed(sessionId, deviceId, OpenLinkRecordingState.REASON_NO_DEVICE), owner)
        if (!watch.canRecord(device)) return publish(failed(sessionId, deviceId, OpenLinkRecordingState.REASON_UNSUPPORTED), owner)
        val held = held(sessionId)
        // Another app's session is not taken over; the same app starting again is a repeat.
        if (held != null && held.owner != owner) return publish(failed(sessionId, deviceId, OpenLinkRecordingState.REASON_BUSY), owner)
        val workout = held ?: Workout(owner, device, request.exerciseType, request.goal).also {
            workouts[sessionId] = it
            kept.put(sessionId, Session(owner, device.id, request.exerciseType, request.goal))
        }
        showActive(sessionId, workout.device)
        command(sessionId, workout, RecordedWorkoutCommand.START)
    }

    fun pause(sessionId: String) = handOn(sessionId, RecordedWorkoutCommand.PAUSE)

    fun resume(sessionId: String) = handOn(sessionId, RecordedWorkoutCommand.RESUME)

    fun stop(sessionId: String) = handOn(sessionId, RecordedWorkoutCommand.STOP)

    private fun handOn(sessionId: String, command: RecordedWorkoutCommand) {
        val workout = held(sessionId) ?: return
        command(sessionId, workout, command)
    }

    private fun command(sessionId: String, workout: Workout, command: RecordedWorkoutCommand) {
        scope.launch {
            workout.lock.withLock {
                val state = ask(sessionId, workout, command)
                report(sessionId, workout, state, asked = command)
            }
        }
    }

    /** The device's answer; null when it could not be reached. A poll of the state lets every other request go first. */
    private suspend fun ask(
        sessionId: String,
        workout: Workout,
        command: RecordedWorkoutCommand,
        known: RecordedWorkoutPhase? = null,
    ): RecordedWorkoutState? = watch.control(
        workout.device, command, sessionId, workout.exerciseType,
        background = command == RecordedWorkoutCommand.STATE || command == RecordedWorkoutCommand.WATCH,
        known = known,
        goal = workout.goal.takeIf { command == RecordedWorkoutCommand.START },
    )

    /** Tells the owner what the watch said; a workout that is over is let go and synced. */
    private fun report(sessionId: String, workout: Workout, state: RecordedWorkoutState?, asked: RecordedWorkoutCommand?) {
        // An explicit command's own answer, not a background poll's: the one event a stale WATCH answer must yield to.
        if (asked != null) workout.generation++
        val deviceId = workout.device.id
        if (state == null) {
            // Out of reach. A start or a stop must be answered; a pause, a resume or a poll waits for the next ask.
            when (asked) {
                RecordedWorkoutCommand.START, RecordedWorkoutCommand.STOP -> {
                    end(sessionId, workout, failed(sessionId, deviceId, OpenLinkRecordingState.REASON_NOT_CONNECTED))
                    // The watch may record all the same: a start whose answer was lost, a workout it could not be told to stop.
                    stopLater(sessionId, workout)
                }
                else -> if (asked != null && workout.last != null) {
                    publish(OpenLinkRecordingState(sessionId, deviceId, phaseOf(workout.last!!), null, clock()), workout.owner)
                }
            }
            return
        }
        val phase = state.phase
        when (phase) {
            RecordedWorkoutPhase.RECORDING, RecordedWorkoutPhase.PAUSED -> {
                if (phase != workout.last || asked != null) {
                    publish(OpenLinkRecordingState(sessionId, deviceId, phaseOf(phase), null, clock()), workout.owner)
                }
                workout.last = phase
                if (workout.poll == null) workout.poll = scope.launch { poll(sessionId, workout) }
            }
            RecordedWorkoutPhase.STOPPED -> {
                val reason = state.reason ?: OpenLinkRecordingState.REASON_STOPPED_ON_DEVICE
                val summary = state.summary?.let(::linkSummary)
                end(sessionId, workout, OpenLinkRecordingState(sessionId, deviceId, OpenLinkRecordingPhase.STOPPED, reason, clock(), summary))
                when {
                    // The watch's own answer to STOP races the recorder's header write (WorkoutRecorder.finish
                    // runs on its own thread, after this answer): asking again shortly after usually finds it.
                    summary == null -> retryForFullerSummary(SUMMARY_WAIT_MILLIS, sessionId, workout, reason, deviceId, summary)
                    // A recovery is worked out two minutes after the stop: once it may be there, the end goes again, fuller.
                    summary.heartRateRecovery1MinBpm == null -> retryForFullerSummary(RECOVERY_WAIT_MILLIS, sessionId, workout, reason, deviceId, summary)
                }
                // The watch keeps the workout a moment after the stop; the sync writes it to Health Connect.
                scope.launch {
                    delay(SYNC_DELAY_MILLIS)
                    syncAfter(deviceId)
                }
            }
            RecordedWorkoutPhase.FAILED -> end(sessionId, workout, failed(sessionId, deviceId, state.reason ?: OpenLinkRecordingState.REASON_UNSUPPORTED))
            // The watch holds none for it: its app was reset, or the workout never began.
            RecordedWorkoutPhase.NONE -> end(sessionId, workout, OpenLinkRecordingState(sessionId, deviceId, OpenLinkRecordingPhase.STOPPED, OpenLinkRecordingState.REASON_HOST_STOPPED, clock()))
        }
    }

    /**
     * Watches the state on the device's link, one ask after the other: the device answers once the
     * phase differs from the one last told, or after its few seconds, so a press on the wrist reaches
     * the app as it happens and the link stays up while the workout runs. Not under the lock, so an
     * app's pause or stop is not held behind it; out of reach, it waits [pollMillis] before asking again.
     *
     * The ask runs outside the lock, so an app's command can queue behind it on the device's one link
     * and be answered and reported before this one's answer comes back: that answer is then of a phase
     * already left behind, and would read as a flap back to it. [Workout.generation] catches that: it
     * is read before the ask and compared after, and an answer from a generation already past is
     * dropped, not published or kept as [Workout.last].
     */
    private suspend fun poll(sessionId: String, workout: Workout) {
        while (true) {
            if (synchronized(this) { workouts[sessionId] } !== workout) return
            val askedAt = clock()
            val askedGeneration = workout.generation
            val state = ask(sessionId, workout, RecordedWorkoutCommand.WATCH, known = workout.last)
            workout.lock.withLock {
                if (synchronized(this) { workouts[sessionId] } !== workout) return
                if (workout.generation == askedGeneration) report(sessionId, workout, state, asked = null)
            }
            when {
                state == null -> delay(pollMillis)
                // A device that answers at once without a change would make this a busy loop.
                clock() - askedAt < MIN_WATCH_MILLIS -> delay(MIN_WATCH_MILLIS)
            }
        }
    }

    /**
     * Asks the watch again after [waitMillis], for a summary [previous] missed (null, right after the stop, or
     * without the recovery yet): the workout is already ended by the time this runs, but [ask] talks to the
     * watch directly and needs no entry in [workouts]. Publishes only a fuller answer, and only if one comes.
     */
    private fun retryForFullerSummary(
        waitMillis: Long,
        sessionId: String,
        workout: Workout,
        reason: String,
        deviceId: String,
        previous: OpenLinkWorkoutSummary?,
    ) {
        scope.launch {
            delay(waitMillis)
            val fuller = ask(sessionId, workout, RecordedWorkoutCommand.STATE)?.summary?.let(::linkSummary)
            if (fuller != null && fuller != previous) {
                publish(OpenLinkRecordingState(sessionId, deviceId, OpenLinkRecordingPhase.STOPPED, reason, clock(), fuller), workout.owner)
            }
        }
    }

    /**
     * Sends the stop after a session that ended for its app with the watch out of reach, every
     * [pollMillis] until the watch answers or [STOP_TRIES] are spent: the app is not told again, the
     * workout it leaves is synced. A new session under the same id ends the tries.
     */
    private fun stopLater(sessionId: String, workout: Workout) {
        scope.launch {
            repeat(STOP_TRIES) {
                delay(pollMillis)
                if (synchronized(this@LinkRecordedWorkouts) { workouts[sessionId] } != null) return@launch
                val state = ask(sessionId, workout, RecordedWorkoutCommand.STOP) ?: return@repeat
                if (state.phase == RecordedWorkoutPhase.STOPPED) {
                    delay(SYNC_DELAY_MILLIS)
                    syncAfter(workout.device.id)
                }
                return@launch
            }
        }
    }

    private fun end(sessionId: String, workout: Workout, state: OpenLinkRecordingState) {
        synchronized(this) {
            if (workouts[sessionId] === workout) {
                workouts.remove(sessionId)
                kept.remove(sessionId)
            }
        }
        _activity.update { it - sessionId }
        // From inside the poll too: it ends at its next wait.
        workout.poll?.cancel()
        workout.poll = null
        publish(state, workout.owner)
    }

    private fun linkSummary(summary: RecordedWorkoutSummary) = OpenLinkWorkoutSummary(
        zoneSeconds = summary.zoneSeconds,
        zoneLowerBoundsBpm = summary.zoneLowerBoundsBpm,
        trimp = summary.trimp,
        heartRateRecovery1MinBpm = summary.recovery1MinBpm,
        heartRateRecovery2MinBpm = summary.recovery2MinBpm,
    )

    private fun failed(sessionId: String, deviceId: String, reason: String) =
        OpenLinkRecordingState(sessionId, deviceId, OpenLinkRecordingPhase.FAILED, reason, clock())

    private fun phaseOf(phase: RecordedWorkoutPhase): OpenLinkRecordingPhase =
        if (phase == RecordedWorkoutPhase.PAUSED) OpenLinkRecordingPhase.PAUSED else OpenLinkRecordingPhase.RECORDING

    private companion object {
        /** How long a device out of reach is left before the next ask. */
        const val POLL_MILLIS = 60_000L

        /** The shortest time between two watches of the state. */
        const val MIN_WATCH_MILLIS = 1_000L

        const val SYNC_DELAY_MILLIS = 5_000L

        /** How often a stop the watch could not be reached for is tried again, one each [POLL_MILLIS]: half an hour. */
        const val STOP_TRIES = 30

        const val PREFS = "openwatch_link_recorded_workouts"

        /** The recovery's two minutes after the stop, and a margin for working its falls out. */
        const val RECOVERY_WAIT_MILLIS = 150_000L

        /** A margin over how long the recorder's own thread takes to write the workout's header after a stop. */
        const val SUMMARY_WAIT_MILLIS = 5_000L
    }
}
