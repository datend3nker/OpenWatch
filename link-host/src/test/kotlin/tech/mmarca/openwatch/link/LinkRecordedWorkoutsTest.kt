package tech.mmarca.openwatch.link

import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.ShadowReference
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openlink.OpenLinkRecordingMode
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkRecordingState
import tech.mmarca.openlink.OpenLinkShadow
import tech.mmarca.openlink.OpenLinkUnits
import tech.mmarca.openwatch.devices.core.RecordedWorkoutCommand
import tech.mmarca.openwatch.devices.core.RecordedWorkoutLive
import tech.mmarca.openwatch.devices.core.RecordedWorkoutLiveAnswer
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase
import tech.mmarca.openwatch.devices.core.RecordedWorkoutProfile
import tech.mmarca.openwatch.devices.core.RecordedWorkoutState
import tech.mmarca.openwatch.devices.core.RecordedWorkoutSummary
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration

@OptIn(ExperimentalCoroutinesApi::class)
class LinkRecordedWorkoutsTest {

    private val owner = "tech.mmarca.openvitals"

    private fun device(id: String, integration: DeviceIntegration) = BleSensorDevice(
        id = id, displayName = id, address = "AA:BB:CC:DD:EE:01", bluetoothName = id, capabilities = emptySet(),
        enabled = true, wheelCircumferenceMm = null, batteryPercent = null, batteryUpdatedAt = null,
        addedAt = Instant.EPOCH, kind = BleDeviceKind.WATCH, integration = integration, lastSyncedAt = null,
    )

    private class FakeWatch(val devices: List<BleSensorDevice>) : LinkRecordedWorkouts.Watch {
        val commands = mutableListOf<RecordedWorkoutCommand>()
        val backgrounds = mutableListOf<Boolean>()
        val goals = mutableListOf<Pair<RecordedWorkoutCommand, String?>>()
        val profiles = mutableListOf<Pair<RecordedWorkoutCommand, RecordedWorkoutProfile?>>()
        var phase = RecordedWorkoutPhase.NONE
        var reason: String? = null
        var reachable = true
        var summary: RecordedWorkoutSummary? = null
        var live = false
        var lap = false
        var liveAnswer: RecordedWorkoutLiveAnswer? = RecordedWorkoutLiveAnswer.Figures(RecordedWorkoutLive(elapsedSeconds = 10, heartRateBpm = 120))
        val liveAsks = mutableListOf<Long>()
        var liveClock: () -> Long = { 0L }

        /** Whether a `LAP`, `PAUSE` or `STOP` was pending (`control` called, not returned) when a live ask was made. */
        val order = mutableListOf<String>()
        var holdControl: CompletableDeferred<Unit>? = null

        override fun reportsLive(device: BleSensorDevice) = live
        override fun takesLap(device: BleSensorDevice) = lap

        override suspend fun live(device: BleSensorDevice, sessionId: String): RecordedWorkoutLiveAnswer? {
            liveAsks += liveClock()
            order += "live"
            return liveAnswer
        }

        /** Set before a `WATCH` call, it gates that call's return at the phase it had when asked, not when answered. */
        var watchGate: CompletableDeferred<Unit>? = null

        val shadows = mutableListOf<Pair<RecordedWorkoutCommand, ShadowReference?>>()

        override fun device(deviceId: String) = devices.firstOrNull { it.id == deviceId }

        override fun canRecord(device: BleSensorDevice) = device.integration == DeviceIntegration.WEAROS

        override suspend fun control(
            device: BleSensorDevice,
            command: RecordedWorkoutCommand,
            sessionId: String,
            exerciseType: Int,
            background: Boolean,
            known: RecordedWorkoutPhase?,
            goal: String?,
            profile: RecordedWorkoutProfile?,
            shadow: ShadowReference?,
        ): RecordedWorkoutState? {
            if (!reachable) return null
            profiles += command to profile
            shadows += command to shadow
            if (command != RecordedWorkoutCommand.WATCH && command != RecordedWorkoutCommand.STATE) order += command.name
            if (command == RecordedWorkoutCommand.PAUSE || command == RecordedWorkoutCommand.LAP) holdControl?.await()
            commands += command
            goals += command to goal
            backgrounds += background
            if (command == RecordedWorkoutCommand.WATCH) {
                val decidedAt = RecordedWorkoutState(phase, 0L, reason, summary.takeIf { phase == RecordedWorkoutPhase.STOPPED })
                watchGate?.await()
                return decidedAt
            }
            when (command) {
                RecordedWorkoutCommand.START -> phase = RecordedWorkoutPhase.RECORDING
                RecordedWorkoutCommand.PAUSE -> phase = RecordedWorkoutPhase.PAUSED
                RecordedWorkoutCommand.RESUME -> phase = RecordedWorkoutPhase.RECORDING
                RecordedWorkoutCommand.STOP -> { phase = RecordedWorkoutPhase.STOPPED; reason = OpenLinkRecordingState.REASON_STOPPED_BY_CLIENT }
                RecordedWorkoutCommand.STATE, RecordedWorkoutCommand.WATCH, RecordedWorkoutCommand.LAP -> Unit
            }
            return RecordedWorkoutState(phase, 0L, reason, summary.takeIf { phase == RecordedWorkoutPhase.STOPPED })
        }
    }

    private val metrics = mutableListOf<Pair<String, OpenLinkLiveMetrics>>()
    private var listening = true
    private val published = mutableListOf<Pair<OpenLinkRecordingState, String>>()
    private val synced = mutableListOf<String>()
    private val watch = FakeWatch(listOf(device("pixel", DeviceIntegration.WEAROS), device("venu", DeviceIntegration.GARMIN)))

    private fun TestScope.recorded(kept: LinkRecordedWorkouts.Kept = LinkRecordedWorkouts.Kept.InMemory()) =
        LinkRecordedWorkouts(watch, { state, owner -> published += state to owner }, { synced += it }, { id, m -> metrics += id to m }, { listening }, backgroundScope, clock = { currentTime }, pollMillis = 20_000L, kept = kept)

    private fun request(deviceId: String = "pixel") =
        OpenLinkRecordingRequest(sessionId = "ride-1", exerciseType = 8, startedAtMillis = 0L, deviceId = deviceId, mode = OpenLinkRecordingMode.RECORD)

    private val phases get() = published.map { it.first.phase to it.first.reason }

    @Test
    fun `a Garmin cannot record one and an unknown device is none`() = runTest {
        val recorded = recorded()
        recorded.start(request("venu"), owner)
        recorded.start(request("gone"), owner)

        assertEquals(
            listOf(OpenLinkRecordingPhase.FAILED to OpenLinkRecordingState.REASON_UNSUPPORTED, OpenLinkRecordingPhase.FAILED to OpenLinkRecordingState.REASON_NO_DEVICE),
            phases,
        )
        assertTrue(watch.commands.isEmpty())
    }

    @Test
    fun `the maximum, the zone bounds and the units go with the start and with nothing else`() = runTest {
        val recorded = recorded()
        recorded.start(request().copy(maxHeartRateBpm = 185, zoneBounds = listOf(100, 120, 140, 160, 175), units = OpenLinkUnits.IMPERIAL), owner)
        runCurrent()
        recorded.pause("ride-1")
        runCurrent()

        val expected = RecordedWorkoutProfile(185, listOf(100, 120, 140, 160, 175), imperial = true)
        assertEquals(RecordedWorkoutCommand.START to expected, watch.profiles.first())
        assertEquals(RecordedWorkoutCommand.PAUSE to null, watch.profiles.first { it.first == RecordedWorkoutCommand.PAUSE })
    }

    @Test
    fun `metric units, or one part alone, are a profile and none at all is no profile`() = runTest {
        val recorded = recorded()
        recorded.start(request().copy(units = OpenLinkUnits.METRIC), owner)
        runCurrent()
        assertEquals(RecordedWorkoutCommand.START to RecordedWorkoutProfile(imperial = false), watch.profiles.first())

        val other = recorded()
        watch.profiles.clear()
        other.start(request().copy(sessionId = "ride-2"), owner)
        runCurrent()
        assertEquals(RecordedWorkoutCommand.START to null, watch.profiles.first())
    }

    @Test
    fun `a shadow goes with the start as the watch's reference, and with nothing else`() = runTest {
        val recorded = recorded()
        val shadow = OpenLinkShadow(
            referenceId = "run", label = "2026-05-01", durationSeconds = 300, distanceMeters = 1000,
            pointDistanceMeters = listOf(0, 1000), pointElapsedSeconds = listOf(0, 300), targetImprovementPercent = 5,
        )
        recorded.start(request().copy(shadow = shadow), owner)
        runCurrent()
        recorded.stop("ride-1")
        runCurrent()

        assertEquals(1000, watch.shadows.first { it.first == RecordedWorkoutCommand.START }.second?.distanceMeters)
        assertEquals(5, watch.shadows.first().second?.targetImprovementPercent)
        assertEquals(emptyList<ShadowReference>(), watch.shadows.filter { it.first != RecordedWorkoutCommand.START }.mapNotNull { it.second })
    }

    @Test
    fun `the goal goes with the start and with nothing else`() = runTest {
        val recorded = recorded()
        recorded.start(request().copy(goal = "pace:10000:3300"), owner)
        runCurrent()
        recorded.pause("ride-1")
        runCurrent()

        assertEquals(RecordedWorkoutCommand.START to "pace:10000:3300", watch.goals.first())
        assertEquals(RecordedWorkoutCommand.PAUSE to null, watch.goals.first { it.first == RecordedWorkoutCommand.PAUSE })
    }

    @Test
    fun `the owner starts, pauses and stops it, each answered, and the watch is synced after`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        recorded.pause("ride-1")
        runCurrent()
        recorded.stop("ride-1")
        runCurrent()

        assertEquals(
            listOf(
                OpenLinkRecordingPhase.RECORDING to null,
                OpenLinkRecordingPhase.PAUSED to null,
                OpenLinkRecordingPhase.STOPPED to OpenLinkRecordingState.REASON_STOPPED_BY_CLIENT,
            ),
            phases,
        )
        assertTrue(published.all { it.second == owner })
        assertTrue(recorded.activity.value.isEmpty())
        advanceTimeBy(6_000)
        assertEquals(listOf("pixel"), synced)
    }

    @Test
    fun `a stop on the wrist reaches the owner at the next ask`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        assertTrue(recorded.activity.value.getValue("ride-1").recorded)
        watch.phase = RecordedWorkoutPhase.STOPPED
        watch.reason = OpenLinkRecordingState.REASON_STOPPED_ON_DEVICE

        advanceTimeBy(20_001)

        assertEquals(OpenLinkRecordingPhase.STOPPED to OpenLinkRecordingState.REASON_STOPPED_ON_DEVICE, phases.last())
        assertTrue(!recorded.holds("ride-1"))
    }

    @Test
    fun `a workout without a position is told to the owner, and that it has one again`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.reason = OpenLinkRecordingState.REASON_NO_GPS
        advanceTimeBy(2_001)
        watch.reason = null
        advanceTimeBy(2_001)

        assertEquals(
            listOf(
                OpenLinkRecordingPhase.RECORDING to null,
                OpenLinkRecordingPhase.RECORDING to OpenLinkRecordingState.REASON_NO_GPS,
                OpenLinkRecordingPhase.RECORDING to null,
            ),
            phases,
        )
    }

    @Test
    fun `a watch out of reach fails a start, and a poll waits for the next ask`() = runTest {
        val recorded = recorded()
        watch.reachable = false
        recorded.start(request(), owner)
        runCurrent()
        assertEquals(listOf(OpenLinkRecordingPhase.FAILED to OpenLinkRecordingState.REASON_NOT_CONNECTED), phases)

        watch.reachable = true
        published.clear()
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        advanceTimeBy(60_001)
        assertEquals(listOf(OpenLinkRecordingPhase.RECORDING to null), phases)
        assertTrue(recorded.holds("ride-1"))
    }

    @Test
    fun `the state is watched on the link as a background ask, and a press on the wrist reaches the owner at once`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()

        assertEquals(RecordedWorkoutCommand.START, watch.commands.first())
        assertEquals(false, watch.backgrounds.first())
        assertTrue("watched after the start", RecordedWorkoutCommand.WATCH in watch.commands)
        assertTrue(watch.commands.indices.filter { watch.commands[it] == RecordedWorkoutCommand.WATCH }.all { watch.backgrounds[it] })

        // The wearer pauses on the watch: the next answer has it, within the second between two asks.
        watch.phase = RecordedWorkoutPhase.PAUSED
        advanceTimeBy(1_001)
        assertEquals(OpenLinkRecordingPhase.PAUSED, published.last().first.phase)
    }

    @Test
    fun `another app's start of a session held here is refused as busy, not taken over`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        recorded.start(request(), "com.example.other")
        runCurrent()

        assertEquals(OpenLinkRecordingPhase.FAILED to OpenLinkRecordingState.REASON_BUSY, phases.last())
        assertEquals("com.example.other", published.last().second)
        assertEquals("one start only", 1, watch.commands.count { it == RecordedWorkoutCommand.START })
    }

    @Test
    fun `the end carries the watch's summary, and comes again once the recovery is worked out`() = runTest {
        val recorded = recorded()
        watch.summary = RecordedWorkoutSummary(zoneSeconds = listOf(60, 600, 0, 0, 0), zoneLowerBoundsBpm = listOf(98, 118, 137, 157, 177), trimp = 12.5)
        recorded.start(request(), owner)
        runCurrent()
        recorded.stop("ride-1")
        runCurrent()

        val end = published.last().first
        assertEquals(OpenLinkRecordingPhase.STOPPED, end.phase)
        assertEquals(listOf(60, 600, 0, 0, 0), end.summary?.zoneSeconds)
        assertEquals(12.5, end.summary?.trimp)

        watch.summary = watch.summary!!.copy(recovery1MinBpm = 24, recovery2MinBpm = 41)
        advanceTimeBy(150_001)

        val fuller = published.last().first
        assertEquals(OpenLinkRecordingPhase.STOPPED, fuller.phase)
        assertEquals(24, fuller.summary?.heartRateRecovery1MinBpm)
        assertEquals(owner, published.last().second)
    }

    @Test
    fun `a stop that answers before the recorder wrote its header still ends up with a summary`() = runTest {
        val recorded = recorded()
        // The watch's own STOP answer races the recorder's header write: no summary yet.
        recorded.start(request(), owner)
        runCurrent()
        recorded.stop("ride-1")
        runCurrent()

        val end = published.last().first
        assertEquals(OpenLinkRecordingPhase.STOPPED, end.phase)
        assertEquals(null, end.summary)

        // The header is written a moment later: a STATE poll now finds it.
        watch.summary = RecordedWorkoutSummary(zoneSeconds = listOf(60, 600, 0, 0, 0), zoneLowerBoundsBpm = listOf(98, 118, 137, 157, 177), trimp = 12.5)
        advanceTimeBy(5_001)

        val fuller = published.last().first
        assertEquals(OpenLinkRecordingPhase.STOPPED, fuller.phase)
        assertEquals(listOf(60, 600, 0, 0, 0), fuller.summary?.zoneSeconds)
        assertEquals(owner, published.last().second)
    }

    @Test
    fun `a stop with no summary at all after the retry publishes nothing more`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        recorded.stop("ride-1")
        runCurrent()
        val publishedSoFar = published.size

        advanceTimeBy(5_001)

        assertEquals(publishedSoFar, published.size)
    }

    @Test
    fun `a watch answer decided before a pause does not flap the reported phase back`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.watchGate = CompletableDeferred()
        // The poll's long-held WATCH is now in flight, holding the phase as it was when asked: RECORDING.
        runCurrent()

        recorded.pause("ride-1")
        runCurrent()
        assertEquals(listOf(OpenLinkRecordingPhase.RECORDING, OpenLinkRecordingPhase.PAUSED), phases.map { it.first })

        // The watch's already-decided RECORDING answer now arrives, after the pause was reported.
        watch.watchGate!!.complete(Unit)
        runCurrent()

        assertEquals(listOf(OpenLinkRecordingPhase.RECORDING, OpenLinkRecordingPhase.PAUSED), phases.map { it.first })
    }

    @Test
    fun `a workout running when the process restarted is taken up again, told to its owner and can be stopped`() = runTest {
        val kept = LinkRecordedWorkouts.Kept.InMemory()
        recorded(kept).start(request(), owner)
        runCurrent()
        published.clear()
        watch.commands.clear()

        // The process restarted: a new instance over what was kept, the watch still recording.
        val restarted = recorded(kept)
        runCurrent()

        assertTrue(restarted.holds("ride-1"))
        assertEquals(listOf(OpenLinkRecordingPhase.RECORDING to null), phases)
        assertEquals(owner, published.last().second)

        restarted.stop("ride-1")
        runCurrent()

        assertTrue(RecordedWorkoutCommand.STOP in watch.commands)
        assertEquals(OpenLinkRecordingPhase.STOPPED to OpenLinkRecordingState.REASON_STOPPED_BY_CLIENT, phases.last())
        assertTrue(kept.all().isEmpty())
    }

    @Test
    fun `a kept workout whose watch is gone is forgotten`() = runTest {
        val kept = LinkRecordedWorkouts.Kept.InMemory()
        kept.put("ride-9", LinkRecordedWorkouts.Session(owner, "gone", 8))

        val recorded = recorded(kept)
        runCurrent()

        assertTrue(!recorded.holds("ride-9"))
        assertTrue(kept.all().isEmpty())
        assertTrue(published.isEmpty())
    }

    @Test
    fun `a stop the watch could not be reached for is sent once it is back, and the workout synced`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        recorded.stop("ride-1")
        runCurrent()
        assertEquals(OpenLinkRecordingPhase.FAILED to OpenLinkRecordingState.REASON_NOT_CONNECTED, phases.last())
        assertTrue(!recorded.holds("ride-1"))
        val told = published.size

        // Still out of reach at the first try, back at the second.
        advanceTimeBy(20_001)
        watch.reachable = true
        advanceTimeBy(20_001)
        advanceTimeBy(5_001)

        assertEquals(RecordedWorkoutCommand.STOP, watch.commands.last())
        assertEquals(RecordedWorkoutPhase.STOPPED, watch.phase)
        assertEquals(listOf("pixel"), synced)
        // The session ended for the app when the stop failed: it is not told again.
        assertEquals(told, published.size)
    }

    private fun TestScope.startLive(): LinkRecordedWorkouts {
        watch.live = true
        watch.liveClock = { currentTime }
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        return recorded
    }

    @Test
    fun `a watch that reports live figures is asked every five seconds and the figures go to the host`() = runTest {
        startLive()
        advanceTimeBy(5_000)
        runCurrent()
        advanceTimeBy(5_000)
        runCurrent()

        assertEquals(listOf(5_000L, 10_000L), watch.liveAsks)
        assertEquals("ride-1", metrics.first().first)
        assertEquals(120, metrics.first().second.heartRateBpm)
        assertEquals(5_000L, metrics.first().second.atMillis)
    }

    @Test
    fun `a paused workout is asked every fifteen seconds, and an unreachable watch every thirty`() = runTest {
        val recorded = startLive()
        recorded.pause("ride-1")
        runCurrent()
        advanceTimeBy(5_000); runCurrent()
        val first = watch.liveAsks.size
        assertEquals(1, first)
        advanceTimeBy(14_999); runCurrent()
        assertEquals(first, watch.liveAsks.size)
        advanceTimeBy(1); runCurrent()
        assertEquals(first + 1, watch.liveAsks.size)

        watch.liveAnswer = null
        advanceTimeBy(15_000); runCurrent()
        val unreachable = watch.liveAsks.size
        advanceTimeBy(29_999); runCurrent()
        assertEquals(unreachable, watch.liveAsks.size)
        advanceTimeBy(1); runCurrent()
        assertEquals(unreachable + 1, watch.liveAsks.size)
    }

    @Test
    fun `nothing is asked of the watch while no client listens, and it goes on when one does`() = runTest {
        listening = false
        startLive()
        advanceTimeBy(60_000); runCurrent()
        assertTrue(watch.liveAsks.isEmpty())
        assertTrue(metrics.isEmpty())
        listening = true
        advanceTimeBy(15_000); runCurrent()
        assertTrue(watch.liveAsks.isNotEmpty())
    }

    @Test
    fun `a watch from before the live figures is never asked for them`() = runTest {
        watch.live = false
        recorded().start(request(), owner)
        runCurrent()
        advanceTimeBy(120_000); runCurrent()
        assertTrue(watch.liveAsks.isEmpty())
        assertTrue(metrics.isEmpty())
        assertTrue("its state is watched all the same", RecordedWorkoutCommand.WATCH in watch.commands)
    }

    @Test
    fun `no live ask goes out after the workout is over`() = runTest {
        val recorded = startLive()
        advanceTimeBy(5_000); runCurrent()
        recorded.stop("ride-1")
        runCurrent()
        val asks = watch.liveAsks.size
        advanceTimeBy(120_000); runCurrent()
        assertEquals(asks, watch.liveAsks.size)
        assertEquals(OpenLinkRecordingPhase.STOPPED, published.last().first.phase)
    }

    @Test
    fun `the watch saying it no longer runs the workout ends it for the owner and ends the live asks`() = runTest {
        startLive()
        // The state poll keeps saying RECORDING, so only the live Over answer can end the workout.
        watch.liveAnswer = RecordedWorkoutLiveAnswer.Over(RecordedWorkoutState(RecordedWorkoutPhase.STOPPED, 0L, OpenLinkRecordingState.REASON_STOPPED_ON_DEVICE))
        advanceTimeBy(5_000); runCurrent()
        assertTrue("the live ask went out", watch.liveAsks.isNotEmpty())
        assertEquals(OpenLinkRecordingPhase.STOPPED, published.last().first.phase)
        val asks = watch.liveAsks.size
        advanceTimeBy(60_000); runCurrent()
        assertEquals(asks, watch.liveAsks.size)
    }

    @Test
    fun `a control command is never queued behind a live ask, and the live ask waits for it`() = runTest {
        val recorded = startLive()
        advanceTimeBy(5_000); runCurrent()
        watch.order.clear()
        val gate = CompletableDeferred<Unit>()
        watch.holdControl = gate
        recorded.pause("ride-1")
        runCurrent()
        // The pause is on the link, unanswered: the due live ask holds back.
        advanceTimeBy(20_000); runCurrent()
        assertEquals(listOf("PAUSE"), watch.order)
        gate.complete(Unit)
        runCurrent()
        advanceTimeBy(1_000); runCurrent()
        assertEquals("PAUSE", watch.order.first())
        assertTrue("then the live ask goes on", "live" in watch.order)
    }

    @Test
    fun `a lap is handed on to a watch that takes one, nudges the figures, and is a no-op for any other`() = runTest {
        val recorded = startLive()
        watch.lap = false
        recorded.lap("ride-1")
        runCurrent()
        assertFalse(RecordedWorkoutCommand.LAP in watch.commands)

        watch.lap = true
        advanceTimeBy(1_000); runCurrent()
        val asks = watch.liveAsks.size
        recorded.lap("ride-1")
        runCurrent()
        assertTrue(RecordedWorkoutCommand.LAP in watch.commands)
        assertEquals("the figures are asked at once, not at the next interval", asks + 1, watch.liveAsks.size)
        assertFalse("a lap tells the owner no state of its own", published.any { it.first.reason == "lap" })
        recorded.lap("unknown")
        runCurrent()
        assertEquals(1, watch.commands.count { it == RecordedWorkoutCommand.LAP })
    }

    @Test
    fun `the summary of a watch that reports live figures is asked sooner, in a ladder, and ends with the recovery`() = runTest {
        val recorded = startLive()
        // The stop answers without a summary: the header is not written yet.
        recorded.stop("ride-1")
        runCurrent()
        assertTrue(published.none { it.first.summary != null })
        watch.summary = RecordedWorkoutSummary(listOf(10, 20, 0, 0, 0), emptyList(), 3.0, null, null)
        advanceTimeBy(1_501); runCurrent()
        assertEquals(listOf(10, 20, 0, 0, 0), published.last().first.summary?.zoneSeconds)
        assertNull(published.last().first.summary?.heartRateRecovery1MinBpm)
        watch.summary = RecordedWorkoutSummary(listOf(10, 20, 0, 0, 0), emptyList(), 3.0, 20, 30)
        advanceTimeBy(65_000); runCurrent()
        assertEquals(30, published.last().first.summary?.heartRateRecovery2MinBpm)
    }
}
