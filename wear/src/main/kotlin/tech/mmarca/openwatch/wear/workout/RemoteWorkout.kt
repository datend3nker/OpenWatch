package tech.mmarca.openwatch.wear.workout

import java.util.Base64
import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.insights.HeartRateZones
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.healthcalculations.insights.ShadowReference
import tech.mmarca.openwatch.wear.MetricStore
import tech.mmarca.openwatch.wearlink.WearLinkShadow
import tech.mmarca.openwatch.wearlink.WearLinkStartProfile
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Command
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Phase
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.State
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * The workout the phone has the watch record for an app ([WearLinkWorkoutControl]): which session
 * it belongs to, and its phase as the workout's own state shows it. The workout is the ordinary one,
 * so the watch's buttons pause and stop it too; the phone learns of that when it asks for the state.
 * The session is kept in the watch's store ([Stored]), so a restarted service still answers for it.
 */
internal class RemoteWorkout(
    private val session: Store,
    private val controls: Controls,
    private val workout: StateFlow<WorkoutUiState>,
    /** A stopped workout's summary, by the start its rows are kept under; read off the main thread. */
    private val summaryOf: (workoutStartMillis: Long) -> WearLinkWorkoutControl.Summary? = { null },
    /** How a `watch` waits between two looks at the workout; the link's thread, which serves one request at a time. */
    private val pause: (Long) -> Unit = Thread::sleep,
    /** The lowest bpm of each heart rate zone, zone 1 first; empty without a basis. */
    private val zoneBounds: () -> List<Int> = { emptyList() },
    /** [zoneBounds] for the workout whose start brought [WearLinkStartProfile]; the watch's own bounds where it has none. */
    private val zoneBoundsFor: (WearLinkStartProfile) -> List<Int> = { zoneBounds() },
    /** [summaryOf] for the workout whose start brought a profile: its zones, not the watch's. */
    private val summaryFor: (workoutStartMillis: Long, WearLinkStartProfile) -> WearLinkWorkoutControl.Summary? = { start, _ -> summaryOf(start) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * The profile the phone's start brought, and the session it was for. Memory only: it is never stored, so a
     * restarted service falls back to the watch's own zones, and it counts for that session's workout alone.
     */
    @Volatile
    private var profile: Pair<String, WearLinkStartProfile>? = null

    /** The shadow's reference that came before a start, and its session. Memory only: it counts for that workout alone. */
    @Volatile
    private var shadow: Pair<String, ShadowReference>? = null
    private val shadowParts = WearLinkShadow.Assembler()

    fun takeShadow(part: WearLinkShadow.Part): Boolean = synchronized(this) {
        // A new transfer retires the last one's reference, whether or not this one comes through.
        if (part.part == 0) shadow = null
        shadowParts.take(part) { id, reference -> shadow = id to reference }
    }

    private fun profileOf(sessionId: String): WearLinkStartProfile? = profile?.takeIf { it.first == sessionId }?.second

    /** What starts and steers the watch's workout; each hands its command to the service and returns. */
    interface Controls {
        fun start(sport: WorkoutSport, goal: WorkoutGoal = WorkoutGoal.Open)
        /** The phone's positions for the workout that began at [workoutStartMillis]. */
        fun phoneFixes(workoutStartMillis: Long, fixes: List<WearLinkWorkoutControl.PhoneFix>) = Unit
        fun pause()
        fun resume()
        fun stop()

        /** The next step of a running plan, or a lap marker. */
        fun lap()
    }

    /**
     * The session of the workout the phone started, with the phase last told and since when, and
     * the start of its workout once the workout shows it ([workoutStartMillis]), by which its summary is read.
     */
    data class Held(
        val sessionId: String,
        val phase: Phase,
        val sinceMillis: Long,
        val reason: String? = null,
        val workoutStartMillis: Long? = null,
    )

    interface Store {
        fun read(): Held?
        fun write(held: Held?)
    }

    /**
     * The state after [control]. A `watch` holds without the lock, and ends at once while [requestWaiting] says the
     * phone has sent its next request: nothing waits behind it, a pause or a stop least of all.
     */
    fun control(control: WearLinkWorkoutControl.Control, requestWaiting: () -> Boolean = { false }): State =
        if (control.command == Command.WATCH) watch(control, requestWaiting) else synchronized(this) { act(control) }

    /** The figures now, from memory: no lock held beyond a look, no wait. `none` for a session this watch holds no workout of. */
    fun live(control: WearLinkWorkoutControl.Control): WearLinkWorkoutControl.LiveAnswer = synchronized(this) {
        val mine = session.read()?.let(::observe)?.takeIf { it.sessionId == control.sessionId }
        val now = workout.value
        val snapshot = now.snapshot
        if (mine == null || mine.phase.isOver || !now.running || snapshot == null) {
            return WearLinkWorkoutControl.LiveAnswer.Unavailable(mine?.let { State(it.sessionId, it.phase, it.sinceMillis, it.reason) } ?: State(control.sessionId, Phase.NONE, clock()))
        }
        val bpm = snapshot.heartRateBpm
        val bounds = profileOf(mine.sessionId)?.let(zoneBoundsFor) ?: zoneBounds()
        val zone = bpm?.let { HeartRateZones.zoneOf(it.toLong(), bounds) }?.plus(1)
        val step = now.steps?.takeIf { !it.done }
        WearLinkWorkoutControl.LiveAnswer.Figures(
            WearLinkWorkoutControl.Live(
                sessionId = control.sessionId,
                shadow = now.shadow?.let { WearLinkWorkoutControl.Shadow(it.leadSeconds, it.leadMeters, it.paceDeltaSecPerKm, it.heartRateDeltaBpm, it.powerDeltaWatts) },
                elapsedSeconds = snapshot.activeSeconds.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                heartRateBpm = bpm,
                zone = zone,
                distanceMetres = snapshot.distanceMetres,
                speedDecimetresPerSecond = snapshot.speedMetresPerSecond?.let { (it * DECIMETRES).roundToInt() },
                altitudeMetres = snapshot.altitudeMetres,
                stepIndex = step?.index,
                stepRemaining = step?.remaining,
                lapCount = now.laps,
            ),
        )
    }

    private fun act(control: WearLinkWorkoutControl.Control): State {
        val held = session.read()?.let(::observe)
        val mine = held?.takeIf { it.sessionId == control.sessionId }
        return when (control.command) {
            Command.START -> {
                // One transfer serves one start, whatever becomes of it.
                val reference = shadow?.takeIf { it.first == control.sessionId }?.second
                shadow = null
                when {
                    mine != null && !mine.phase.isOver -> mine.state()
                    // Another session's start counts as busy before the recorder shows it running, or its figures would answer to this id.
                    workout.value.running || held?.phase?.isOver == false -> State(control.sessionId, Phase.FAILED, clock(), WearLinkWorkoutControl.REASON_BUSY)
                    else -> {
                        val sport = WorkoutSport.fromExerciseType(control.exerciseType)
                            ?: return State(control.sessionId, Phase.FAILED, clock(), WearLinkWorkoutControl.REASON_UNSUPPORTED)
                        // A reference is the goal itself: the phone names none beside it.
                        controls.start(sport, goal = reference?.let(WorkoutGoal::Shadow) ?: WorkoutGoal.fromId(control.goal))
                        // This session's own, or none: a profile of an earlier session is dropped with the start of the next.
                        profile = control.profile?.let { control.sessionId to it }
                        keep(Held(control.sessionId, Phase.RECORDING, clock())).state()
                    }
                }
            }
            Command.PAUSE -> steer(mine, control, Phase.RECORDING, Phase.PAUSED, controls::pause)
            Command.RESUME -> steer(mine, control, Phase.PAUSED, Phase.RECORDING, controls::resume)
            Command.STOP -> when {
                mine == null -> State(control.sessionId, Phase.NONE, clock())
                mine.phase.isOver -> mine.state()
                else -> {
                    val started = mine.workoutStartMillis ?: workout.value.startMillis.takeIf { workout.value.running }
                    controls.stop()
                    keep(
                        mine.copy(phase = Phase.STOPPED, sinceMillis = clock(), reason = WearLinkWorkoutControl.REASON_STOPPED_BY_CLIENT, workoutStartMillis = started),
                    ).state()
                }
            }
            Command.STATE -> mine?.state() ?: State(control.sessionId, Phase.NONE, clock())
            Command.WATCH -> watch(control) { false }
            Command.LAP -> steerLap(mine, control)
            Command.FIX -> {
                // Named by its start: another workout may run already before this one was seen to stop.
                if (mine != null && !mine.phase.isOver) mine.workoutStartMillis?.let { controls.phoneFixes(it, control.fixes) }
                mine?.state() ?: State(control.sessionId, Phase.NONE, clock())
            }
            Command.LIVE -> mine?.state() ?: State(control.sessionId, Phase.NONE, clock())
        }
    }

    /**
     * The state once its phase differs from the one the phone knows, or after
     * [WearLinkWorkoutControl.MAX_WATCH_SECONDS]: a press on the wrist is answered as it is seen.
     */
    private fun watch(control: WearLinkWorkoutControl.Control, requestWaiting: () -> Boolean): State {
        val until = clock() + WearLinkWorkoutControl.MAX_WATCH_SECONDS * MILLIS_PER_SECOND
        while (true) {
            val mine = synchronized(this) { session.read()?.let(::observe)?.takeIf { it.sessionId == control.sessionId } }
                ?: return State(control.sessionId, Phase.NONE, clock())
            if (mine.phase != control.known || mine.phase.isOver || clock() >= until || requestWaiting()) return synchronized(this) { mine.state() }
            pause(WATCH_LOOK_MILLIS)
        }
    }

    /** A lap while recording: the workout takes it a moment later, so the phase stays as it is. */
    private fun steerLap(mine: Held?, control: WearLinkWorkoutControl.Control): State {
        if (mine == null) return State(control.sessionId, Phase.NONE, clock())
        if (mine.phase == Phase.RECORDING) controls.lap()
        return mine.state()
    }

    private fun steer(mine: Held?, control: WearLinkWorkoutControl.Control, from: Phase, to: Phase, act: () -> Unit): State {
        if (mine == null) return State(control.sessionId, Phase.NONE, clock())
        if (mine.phase != from) return mine.state()
        act()
        return keep(mine.copy(phase = to, sinceMillis = clock())).state()
    }

    /** The phase the workout is in now: a press on the watch, or a stop there, counts from when it is seen. */
    private fun observe(seen: Held): Held {
        val now = workout.value
        // The workout's start, once it runs: what its summary is read by after the stop.
        // It also says the workout ran at all, so one that shows no start is marked by when it was asked for.
        val held = if (seen.workoutStartMillis == null && !seen.phase.isOver && now.running) {
            keep(seen.copy(workoutStartMillis = now.startMillis ?: seen.sinceMillis))
        } else {
            seen
        }
        // The service takes a command a moment after it was handed over: until then the workout shows the phase before.
        if (held.phase.isOver || clock() - held.sinceMillis < SETTLE_MILLIS) return held
        // A workout that began and ended between two looks left its start behind in the workout's state.
        val ranSince = now.startMillis?.takeIf { !now.running && it >= held.sinceMillis - SETTLE_MILLIS }
        val phase = when {
            // Never seen running since the start was handed over: the service could not start it
            // (a grant is missing, the recorder refused), which is no workout stopped on the wrist.
            !now.running && held.workoutStartMillis == null && ranSince == null -> Phase.FAILED
            !now.running -> Phase.STOPPED
            now.snapshot?.paused == true -> Phase.PAUSED
            else -> Phase.RECORDING
        }
        if (phase == held.phase) return held
        val reason = when (phase) {
            Phase.STOPPED -> WearLinkWorkoutControl.REASON_STOPPED_ON_DEVICE
            Phase.FAILED -> WearLinkWorkoutControl.REASON_NOT_STARTED
            else -> null
        }
        return keep(held.copy(phase = phase, sinceMillis = clock(), reason = reason, workoutStartMillis = held.workoutStartMillis ?: ranSince))
    }

    /** Runs without the route its sport has: the location was not allowed, is switched off, or waits for the app ([GpsProblem]). */
    private fun WorkoutUiState.lacksGps(): Boolean = running && sport?.gps == true && (!gps || gpsProblem != null)

    private fun keep(held: Held): Held = held.also(session::write)

    /** A stopped workout carries its summary; it is read again at each ask, so a recovery measured after the stop joins it. */
    private fun Held.state() = State(
        sessionId, phase, sinceMillis,
        reason = if (phase.isOver) reason else WearLinkWorkoutControl.REASON_NO_GPS.takeIf { workout.value.lacksGps() },
        summary = if (phase == Phase.STOPPED) workoutStartMillis?.let { start -> profileOf(sessionId)?.let { summaryFor(start, it) } ?: summaryOf(start) } else null,
    )

    private companion object {
        const val SETTLE_MILLIS = 5_000L

        /** Four looks a second: a press on the wrist reaches the phone within a quarter second of the service taking it. */
        const val WATCH_LOOK_MILLIS = 250L
        const val MILLIS_PER_SECOND = 1_000L
        const val DECIMETRES = 10
    }

    /**
     * The session in the watch's store, one state row: `<session> <phase> <since> <reason|-> <workoutStart|->`,
     * the session as base64url of its UTF-8, as the link carries it, so it holds no space.
     */
    class Stored(private val store: MetricStore) : Store {
        override fun read(): Held? {
            val fields = store.state(KEY)?.split(' ') ?: return null
            if (fields.size != 5) return null
            val id = runCatching { String(Base64.getUrlDecoder().decode(fields[0]), Charsets.UTF_8) }.getOrNull() ?: return null
            val phase = Phase.fromWord(fields[1]) ?: return null
            val since = fields[2].toLongOrNull() ?: return null
            return Held(id, phase, since, fields[3].takeIf { it != NO_REASON }, fields[4].toLongOrNull())
        }

        override fun write(held: Held?) {
            if (held == null) {
                store.clearState(KEY)
                return
            }
            val id = Base64.getUrlEncoder().withoutPadding().encodeToString(held.sessionId.toByteArray(Charsets.UTF_8))
            store.setState(KEY, "$id ${held.phase.word} ${held.sinceMillis} ${held.reason ?: NO_REASON} ${held.workoutStartMillis ?: NO_REASON}")
        }

        private companion object {
            const val KEY = "remote_workout"
            const val NO_REASON = "-"
        }
    }
}
