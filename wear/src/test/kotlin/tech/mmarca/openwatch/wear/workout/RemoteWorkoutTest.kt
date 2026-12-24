package tech.mmarca.openwatch.wear.workout

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.ShadowReference
import tech.mmarca.openwatch.wearlink.WearLinkShadow
import tech.mmarca.openwatch.wearlink.WearLinkStartProfile
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Command
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Control
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Phase
import tech.mmarca.openwatch.wearlink.WorkoutSport

class RemoteWorkoutTest {

    private var now = 1_000_000L
    private val workout = MutableStateFlow(WorkoutUiState())
    private val commands = mutableListOf<String>()
    private val goals = mutableListOf<WorkoutGoal>()

    private val store = object : RemoteWorkout.Store {
        var held: RemoteWorkout.Held? = null
        override fun read() = held
        override fun write(held: RemoteWorkout.Held?) { this.held = held }
    }

    private val controls = object : RemoteWorkout.Controls {
        override fun start(sport: WorkoutSport, goal: WorkoutGoal) {
            commands += "start ${sport.name}"
            goals += goal
        }
        override fun pause() { commands += "pause" }
        override fun resume() { commands += "resume" }
        override fun stop() { commands += "stop" }
        override fun lap() { commands += "lap" }
    }

    private val remote = RemoteWorkout(store, controls, workout, zoneBounds = { listOf(98, 118, 137, 157, 177) }) { now }

    private fun running(paused: Boolean = false) {
        workout.value = WorkoutUiState(
            sport = WorkoutSport.BIKING, running = true,
            snapshot = WorkoutSnapshot(60, paused, null, null, null, null, null, null, null, 120, 118, 130, waitingForFix = false),
        )
    }

    private fun send(command: Command, session: String = "ride-1") = remote.control(Control(command, session, exerciseType = 8))

    @Test
    fun `a start's goal reaches the workout`() {
        remote.control(Control(Command.START, "ride-1", exerciseType = 8, goal = "time:1800"))

        assertEquals(listOf(WorkoutGoal.Time(1800)), goals)
    }

    @Test
    fun `a shadow handed over before a start is its goal, though the start names none`() {
        val reference = ShadowReference(1000, 300, listOf(0, 1000), listOf(0, 300))
        WearLinkShadow.parts("ride-1", reference).forEach { assertTrue(remote.takeShadow(it)) }

        send(Command.START)

        assertEquals(listOf<WorkoutGoal>(WorkoutGoal.Shadow(reference)), goals)
    }

    @Test
    fun `a second session's start before the first one runs is busy`() {
        send(Command.START)

        assertEquals(Phase.FAILED, send(Command.START, "ride-2").phase)
        assertEquals("ride-1", store.held?.sessionId)
    }

    // The profile of a start: its bounds replace the watch's for that session, and only that session.
    private val ownBounds = listOf(98, 118, 137, 157, 177)
    private val profile = WearLinkStartProfile(185, listOf(60, 70, 80, 90, 100), imperial = false)
    private val profiled = RemoteWorkout(
        store, controls, workout,
        zoneBounds = { ownBounds },
        zoneBoundsFor = { it.zoneBoundsBpm },
        summaryOf = { WearLinkWorkoutControl.Summary(zoneLowerBoundsBpm = ownBounds) },
        summaryFor = { _, p -> WearLinkWorkoutControl.Summary(zoneLowerBoundsBpm = p.zoneBoundsBpm) },
    ) { now }

    private fun zoneOf(remote: RemoteWorkout, session: String = "ride-1") =
        (remote.live(Control(Command.LIVE, session)) as WearLinkWorkoutControl.LiveAnswer.Figures).live.zone

    @Test
    fun `a start's profile gives the zone of its session, and the watch's own bounds are what a start without one has`() {
        profiled.control(Control(Command.START, "ride-1", exerciseType = 8, profile = profile))
        runningWith(hr = 152)
        // 152 bpm is zone 3 on the watch's own bounds and zone 5 on the profile's.
        assertEquals(5, zoneOf(profiled))

        // The next session started without a profile does not inherit it.
        profiled.control(Control(Command.STOP, "ride-1"))
        workout.value = WorkoutUiState()
        profiled.control(Control(Command.START, "ride-2", exerciseType = 8))
        runningWith(hr = 152)
        assertEquals(3, zoneOf(profiled, "ride-2"))
    }

    @Test
    fun `the profile counts for its workout's summary and the next start's summary is the watch's own`() {
        profiled.control(Control(Command.START, "ride-1", exerciseType = 8, profile = profile))
        workout.value = WorkoutUiState(sport = WorkoutSport.BIKING, running = true, startMillis = 777L)
        now += 10_000
        assertEquals(profile.zoneBoundsBpm, profiled.control(Control(Command.STOP, "ride-1")).summary?.zoneLowerBoundsBpm)

        workout.value = WorkoutUiState()
        profiled.control(Control(Command.START, "ride-2", exerciseType = 8))
        workout.value = WorkoutUiState(sport = WorkoutSport.BIKING, running = true, startMillis = 888L)
        now += 10_000
        assertEquals(ownBounds, profiled.control(Control(Command.STOP, "ride-2")).summary?.zoneLowerBoundsBpm)
    }

    @Test
    fun `a restarted service has no profile and the held session falls back to the watch's own bounds`() {
        profiled.control(Control(Command.START, "ride-1", exerciseType = 8, profile = profile))
        runningWith(hr = 152)
        val restarted = RemoteWorkout(store, controls, workout, zoneBounds = { ownBounds }, zoneBoundsFor = { it.zoneBoundsBpm }) { now }
        assertEquals(3, zoneOf(restarted))
    }

    @Test
    fun `a profile is not written to the store`() {
        profiled.control(Control(Command.START, "ride-1", exerciseType = 8, profile = profile))
        assertEquals(RemoteWorkout.Held("ride-1", Phase.RECORDING, now), store.held)
    }

    @Test
    fun `a start without a goal, or with one this watch does not know, has none`() {
        remote.control(Control(Command.START, "ride-1", exerciseType = 8, goal = "swim:3"))

        assertEquals(listOf(WorkoutGoal.Open), goals)
    }

    @Test
    fun `the phone starts, pauses, resumes and stops the workout of its session`() {
        assertEquals(Phase.RECORDING, send(Command.START).phase)
        running()
        now += 10_000
        assertEquals(Phase.PAUSED, send(Command.PAUSE).phase)
        running(paused = true)
        now += 10_000
        assertEquals(Phase.RECORDING, send(Command.RESUME).phase)
        running()
        now += 10_000
        val stopped = send(Command.STOP)

        assertEquals(Phase.STOPPED, stopped.phase)
        assertEquals(WearLinkWorkoutControl.REASON_STOPPED_BY_CLIENT, stopped.reason)
        assertEquals(listOf("start BIKING", "pause", "resume", "stop"), commands)
    }

    @Test
    fun `a stop on the watch is seen at the next ask, a command not yet taken is not mistaken for one`() {
        send(Command.START)
        // The service has not started it yet: still recording, not stopped.
        assertEquals(Phase.RECORDING, send(Command.STATE).phase)
        running()
        // Seen running, as the phone's watch of the state sees it within a second.
        assertEquals(Phase.RECORDING, send(Command.STATE).phase)
        now += 60_000
        workout.value = WorkoutUiState()

        val seen = send(Command.STATE)

        assertEquals(Phase.STOPPED, seen.phase)
        assertEquals(WearLinkWorkoutControl.REASON_STOPPED_ON_DEVICE, seen.reason)
        assertEquals(now, seen.atMillis)
    }

    @Test
    fun `a ride without a position says so while it runs, and no longer once the GPS is back`() {
        send(Command.START)
        running()
        workout.value = workout.value.copy(gps = true)
        assertEquals(null, send(Command.STATE).reason)

        workout.value = workout.value.copy(gpsProblem = GpsProblem.NEEDS_APP)
        assertEquals(Phase.RECORDING to WearLinkWorkoutControl.REASON_NO_GPS, send(Command.STATE).let { it.phase to it.reason })

        workout.value = workout.value.copy(gpsProblem = null)
        assertEquals(null, send(Command.STATE).reason)

        // The location was never allowed: the workout records no route at all.
        workout.value = workout.value.copy(gps = false)
        assertEquals(WearLinkWorkoutControl.REASON_NO_GPS, send(Command.STATE).reason)
    }

    @Test
    fun `a start while another workout runs is busy, a repeated start answers the same, another session sees none`() {
        running()
        assertEquals(WearLinkWorkoutControl.REASON_BUSY, send(Command.START).reason)

        workout.value = WorkoutUiState()
        send(Command.START)
        assertEquals(Phase.RECORDING, send(Command.START).phase)
        assertEquals(listOf("start BIKING"), commands)
        assertEquals(Phase.NONE, send(Command.STATE, session = "other").phase)
        assertEquals(Phase.NONE, send(Command.STOP, session = "other").phase)
    }

    @Test
    fun `a stopped workout carries the summary of the workout it began, read at each ask`() {
        val summaries = mutableMapOf<Long, WearLinkWorkoutControl.Summary>()
        val remote = RemoteWorkout(store, controls, workout, summaryOf = { summaries[it] }) { now }
        remote.control(Control(Command.START, "ride-1", exerciseType = 8))
        workout.value = WorkoutUiState(
            sport = WorkoutSport.BIKING, running = true, startMillis = 777L,
            snapshot = WorkoutSnapshot(60, false, null, null, null, null, null, null, null, 120, 118, 130, waitingForFix = false),
        )
        now += 10_000
        assertEquals("no summary while it runs", null, remote.control(Control(Command.STATE, "ride-1")).summary)

        summaries[777L] = WearLinkWorkoutControl.Summary(zoneSeconds = listOf(60, 0, 0, 0, 0), trimp = 4.0)
        val stopped = remote.control(Control(Command.STOP, "ride-1"))
        assertEquals(listOf(60, 0, 0, 0, 0), stopped.summary?.zoneSeconds)

        // The recovery comes two minutes later; the next ask has it.
        summaries[777L] = summaries.getValue(777L).copy(recovery1MinBpm = 22)
        assertEquals(22, remote.control(Control(Command.STATE, "ride-1")).summary?.recovery1MinBpm)
    }

    @Test
    fun `a watch answers as soon as the wrist pauses the workout, or after its five seconds`() {
        var looks = 0
        val remote = RemoteWorkout(store, controls, workout, pause = { millis ->
            now += millis
            // The wearer presses pause on the watch two seconds in.
            if (++looks == 8) running(paused = true)
        }) { now }
        remote.control(Control(Command.START, "ride-1", exerciseType = 8))
        running()
        now += 10_000

        val paused = remote.control(Control(Command.WATCH, "ride-1", known = Phase.RECORDING))
        assertEquals(Phase.PAUSED, paused.phase)
        assertEquals(8, looks)

        val quiet = remote.control(Control(Command.WATCH, "ride-1", known = Phase.PAUSED))
        assertEquals("nothing changed: the current state after five seconds", Phase.PAUSED, quiet.phase)
        assertEquals(8 + 20, looks)
        assertEquals(Phase.NONE, remote.control(Control(Command.WATCH, "other", known = Phase.RECORDING)).phase)
    }

    @Test
    fun `a start the service never took is a failure, not a stop on the wrist`() {
        assertEquals(Phase.RECORDING, send(Command.START).phase)
        // Within the moment the service may take: still recording.
        now += 2_000
        assertEquals(Phase.RECORDING, send(Command.STATE).phase)
        now += 4_000

        val seen = send(Command.STATE)

        assertEquals(Phase.FAILED, seen.phase)
        assertEquals(WearLinkWorkoutControl.REASON_NOT_STARTED, seen.reason)
        // The session id is free again for another try.
        assertEquals(Phase.RECORDING, send(Command.START).phase)
    }

    @Test
    fun `a workout that began and ended between two looks is a stop`() {
        send(Command.START)
        now += 60_000
        // Never seen running: the workout's state shows the one that finished, begun after the start was asked.
        workout.value = WorkoutUiState(sport = WorkoutSport.BIKING, running = false, finished = true, startMillis = now - 59_000)

        val seen = send(Command.STATE)

        assertEquals(Phase.STOPPED, seen.phase)
        assertEquals(WearLinkWorkoutControl.REASON_STOPPED_ON_DEVICE, seen.reason)
    }

    private fun runningWith(
        paused: Boolean = false, steps: StepsTracker.Position? = null, laps: Int = 0, hr: Int? = 152, gps: Boolean = true,
    ) {
        workout.value = WorkoutUiState(
            sport = WorkoutSport.BIKING, running = true, steps = steps, laps = laps,
            snapshot = WorkoutSnapshot(
                3_725, paused, 18_400.takeIf { gps }, 6.1.takeIf { gps && !paused }, null, null, null, null, null, hr, 118, 130,
                waitingForFix = false, altitudeMetres = 412.takeIf { gps },
            ),
        )
    }

    private fun live(session: String = "ride-1") = remote.live(Control(Command.LIVE, session))

    @Test
    fun `live while recording gives the figures in wire units, the zone off the watch's bounds`() {
        send(Command.START)
        runningWith(laps = 3)
        now += 10_000

        val figures = (live() as WearLinkWorkoutControl.LiveAnswer.Figures).live

        assertEquals(WearLinkWorkoutControl.Live("ride-1", 3_725, 152, 3, 18_400, 61, 412, null, null, 3), figures)
        assertEquals("one line, as the wire carries it", figures, WearLinkWorkoutControl.parseLive(WearLinkWorkoutControl.formatLive(figures)))
    }

    @Test
    fun `live carries the plan's step and what is left of it, and misses what the watch lacks`() {
        send(Command.START)
        runningWith(steps = StepsTracker.Position(2, 5, null, 340, false), hr = null, gps = false)
        now += 10_000

        val figures = (live() as WearLinkWorkoutControl.LiveAnswer.Figures).live

        assertEquals(WearLinkWorkoutControl.Live("ride-1", 3_725, null, null, null, null, null, 2, 340, 0), figures)
        // A heart rate under the first zone has no zone.
        runningWith(hr = 80)
        assertEquals(null, (live() as WearLinkWorkoutControl.LiveAnswer.Figures).live.zone)
    }

    @Test
    fun `live while paused still gives the figures, without a speed`() {
        send(Command.START)
        runningWith(paused = true)
        now += 10_000

        val figures = (live() as WearLinkWorkoutControl.LiveAnswer.Figures).live

        assertEquals(null, figures.speedDecimetresPerSecond)
        assertEquals(18_400, figures.distanceMetres)
    }

    @Test
    fun `live is none for another session, before a start and after the workout ended`() {
        assertEquals(Phase.NONE, (live() as WearLinkWorkoutControl.LiveAnswer.Unavailable).state.phase)
        send(Command.START)
        runningWith()
        now += 10_000
        assertEquals(Phase.NONE, (live("other") as WearLinkWorkoutControl.LiveAnswer.Unavailable).state.phase)
        workout.value = WorkoutUiState(startMillis = 1L)
        val ended = (live() as WearLinkWorkoutControl.LiveAnswer.Unavailable).state
        assertEquals(Phase.STOPPED, ended.phase)
    }

    @Test
    fun `lap goes to the workout while recording, is answered with the state and does nothing for a stranger or a pause`() {
        send(Command.START)
        runningWith()
        now += 10_000
        assertEquals(Phase.RECORDING, send(Command.LAP).phase)
        assertEquals(listOf("start BIKING", "lap"), commands)

        send(Command.PAUSE)
        runningWith(paused = true)
        now += 10_000
        assertEquals(Phase.PAUSED, send(Command.LAP).phase)
        assertEquals(Phase.NONE, send(Command.LAP, "other").phase)
        assertEquals(listOf("start BIKING", "lap", "pause"), commands)
    }

    @Test
    fun `a pause is answered while a hold waits for its five seconds, and a waiting request ends the hold`() {
        send(Command.START)
        runningWith()
        now += 10_000
        var released = false
        var paused: WearLinkWorkoutControl.State? = null
        val remote = RemoteWorkout(store, controls, workout, pause = { millis ->
            now += millis
            // While the hold sleeps, another connection's pause is served: no lock is held across the sleep.
            if (paused == null) paused = this.remote.control(Control(Command.PAUSE, "ride-1"))
        }) { now }

        val held = remote.control(Control(Command.WATCH, "ride-1", known = Phase.RECORDING)) { released }
        assertEquals(Phase.PAUSED, paused?.phase)
        assertEquals(Phase.PAUSED, held.phase)

        released = true
        val quick = remote.control(Control(Command.WATCH, "ride-1", known = Phase.PAUSED)) { true }
        assertEquals(Phase.PAUSED, quick.phase)
    }
}
