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
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openlink.OpenLinkRecordingMode
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkRecordingState
import tech.mmarca.openwatch.devices.core.RecordedWorkoutCommand
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase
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
        var phase = RecordedWorkoutPhase.NONE
        var reason: String? = null
        var reachable = true
        var summary: RecordedWorkoutSummary? = null

        /** Set before a `WATCH` call, it gates that call's return at the phase it had when asked, not when answered. */
        var watchGate: CompletableDeferred<Unit>? = null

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
        ): RecordedWorkoutState? {
            if (!reachable) return null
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
                RecordedWorkoutCommand.STATE, RecordedWorkoutCommand.WATCH -> Unit
            }
            return RecordedWorkoutState(phase, 0L, reason, summary.takeIf { phase == RecordedWorkoutPhase.STOPPED })
        }
    }

    private val published = mutableListOf<Pair<OpenLinkRecordingState, String>>()
    private val synced = mutableListOf<String>()
    private val watch = FakeWatch(listOf(device("pixel", DeviceIntegration.WEAROS), device("venu", DeviceIntegration.GARMIN)))

    private fun TestScope.recorded(kept: LinkRecordedWorkouts.Kept = LinkRecordedWorkouts.Kept.InMemory()) =
        LinkRecordedWorkouts(watch, { state, owner -> published += state to owner }, { synced += it }, backgroundScope, clock = { currentTime }, pollMillis = 20_000L, kept = kept)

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
}
