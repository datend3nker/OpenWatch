package tech.mmarca.openwatch.link

import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.ShadowReference
import tech.mmarca.openlink.OpenLinkGpsSource
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openlink.OpenLinkRecordingMode
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkRecordingState
import tech.mmarca.openwatch.devices.core.RecordedWorkoutCommand
import tech.mmarca.openwatch.devices.core.RecordedWorkoutFix
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase
import tech.mmarca.openwatch.devices.core.RecordedWorkoutProfile
import tech.mmarca.openwatch.devices.core.RecordedWorkoutState
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration

@OptIn(ExperimentalCoroutinesApi::class)
class LinkRecordedWorkoutsFallbackTest {

    private val owner = "tech.mmarca.openvitals"

    private val pixel = BleSensorDevice(
        id = "pixel", displayName = "pixel", address = "AA:BB:CC:DD:EE:01", bluetoothName = "pixel", capabilities = emptySet(),
        enabled = true, wheelCircumferenceMm = null, batteryPercent = null, batteryUpdatedAt = null,
        addedAt = Instant.EPOCH, kind = BleDeviceKind.WATCH, integration = DeviceIntegration.WEAROS, lastSyncedAt = null,
    )

    private class Watch(val device: BleSensorDevice) : LinkRecordedWorkouts.Watch {
        var reachable = true
        var live = true
        var phase = RecordedWorkoutPhase.NONE
        var takesFixes = false
        val fixes = mutableListOf<RecordedWorkoutFix>()
        override fun takesPhoneFixes(device: BleSensorDevice) = takesFixes
        override suspend fun phoneFixes(device: BleSensorDevice, sessionId: String, fixes: List<RecordedWorkoutFix>): Boolean {
            this.fixes += fixes
            return true
        }
        override fun device(deviceId: String) = device.takeIf { it.id == deviceId }
        override fun canRecord(device: BleSensorDevice) = true
        override fun reportsLive(device: BleSensorDevice) = live
        override suspend fun control(
            device: BleSensorDevice, command: RecordedWorkoutCommand, sessionId: String, exerciseType: Int, background: Boolean,
            known: RecordedWorkoutPhase?, goal: String?, profile: RecordedWorkoutProfile?, shadow: ShadowReference?,
        ): RecordedWorkoutState? {
            if (!reachable) return null
            when (command) {
                RecordedWorkoutCommand.START -> phase = RecordedWorkoutPhase.RECORDING
                RecordedWorkoutCommand.STOP -> phase = RecordedWorkoutPhase.STOPPED
                else -> Unit
            }
            return RecordedWorkoutState(phase, 0L)
        }
    }

    private class Source(var result: PhoneLocationSource.Start = PhoneLocationSource.Start.STARTED) : PhoneLocationSource {
        var starts = 0
        var stops = 0
        var onFix: ((PhoneFix) -> Unit)? = null
        var onFailed: (() -> Unit)? = null
        override fun start(onFix: (PhoneFix) -> Unit, onFailed: () -> Unit): PhoneLocationSource.Start {
            starts++
            this.onFix = onFix
            this.onFailed = onFailed
            return result
        }
        override fun stop() { stops++ }
    }

    private val watch = Watch(pixel)
    private val source = Source()
    private val published = mutableListOf<OpenLinkRecordingState>()
    private val metrics = mutableListOf<OpenLinkLiveMetrics>()
    private var enabled = true

    private fun TestScope.recorded() = LinkRecordedWorkouts(
        watch, { state, _ -> published += state }, {}, { _, m -> metrics += m }, { true }, backgroundScope,
        clock = { currentTime }, pollMillis = 20_000L, phoneSource = source, fallbackEnabled = { enabled },
    )

    private fun request() = OpenLinkRecordingRequest(sessionId = "ride-1", exerciseType = 8, startedAtMillis = 0L, deviceId = "pixel", mode = OpenLinkRecordingMode.RECORD)

    @Test
    fun `a watch out of reach past the grace hands the training to the phone, and its stop is no failure`() = runTest {
        val recorded = recorded()
        // The test clock starts at 0, which no stretch may start at.
        advanceTimeBy(1_000)
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        advanceTimeBy(60_000)
        assertEquals(0, source.starts)
        advanceTimeBy(120_000)
        assertEquals(1, source.starts)

        source.onFix!!(PhoneFix(currentTime, 48.0, 10.0, accuracyMeters = 5f))
        source.onFix!!(PhoneFix(currentTime + 10_000, 48.0009, 10.0, accuracyMeters = 5f))
        recorded.stop("ride-1")
        runCurrent()

        assertEquals(OpenLinkRecordingPhase.STOPPED, published.last().phase)
        assertEquals(OpenLinkRecordingState.REASON_STOPPED_BY_CLIENT, published.last().reason)
        val segment = published.last().summary!!.phoneSegments.single()
        assertTrue(segment.isValid)
        assertTrue(segment.distanceMeters!! in 98..102)
        assertTrue(metrics.isNotEmpty())
        assertEquals(1, source.stops)
        assertTrue(recorded.activity.value.isEmpty())
    }

    @Test
    fun `a stretch the phone recorded is in the summary of the watch's own stop`() = runTest {
        val recorded = recorded()
        // No stretch may start at the test clock's 0.
        advanceTimeBy(1_000)
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        advanceTimeBy(200_000)
        source.onFix!!(PhoneFix(currentTime, 48.0, 10.0, accuracyMeters = 5f))
        advanceTimeBy(10_000)
        source.onFix!!(PhoneFix(currentTime, 48.0009, 10.0, accuracyMeters = 5f))
        watch.reachable = true
        advanceTimeBy(60_000)
        recorded.stop("ride-1")
        runCurrent()

        assertTrue(published.last().summary!!.phoneSegments.single().isValid)
    }

    @Test
    fun `a workout on the phone's gps sends the positions to the watch and stops with it`() = runTest {
        watch.takesFixes = true
        val gps = Source()
        val recorded = LinkRecordedWorkouts(
            watch, { state, _ -> published += state }, {}, { _, _ -> }, { true }, backgroundScope,
            clock = { currentTime }, pollMillis = 20_000L, phoneSource = source, fallbackEnabled = { false },
            gpsSource = gps, phoneGpsEnabled = { true },
        )
        recorded.start(request().copy(gpsSource = OpenLinkGpsSource.PHONE), owner)
        runCurrent()
        assertEquals(1, gps.starts)
        advanceTimeBy(PhoneGpsFeed.SEND_MILLIS)
        gps.onFix!!(PhoneFix(currentTime, 48.0, 10.0, accuracyMeters = 5f))
        runCurrent()
        assertEquals(1, watch.fixes.size)
        recorded.stop("ride-1")
        runCurrent()
        assertEquals(1, gps.stops)
    }

    @Test
    fun `the watch's own gps is asked for without the setting or the capability`() = runTest {
        val gps = Source()
        val recorded = LinkRecordedWorkouts(
            watch, { _, _ -> }, {}, { _, _ -> }, { true }, backgroundScope,
            clock = { currentTime }, phoneSource = source, gpsSource = gps, phoneGpsEnabled = { true },
        )
        recorded.start(request().copy(gpsSource = OpenLinkGpsSource.PHONE), owner)
        runCurrent()
        assertEquals(0, gps.starts)
    }

    @Test
    fun `without a track the stop of a watch out of reach is still not connected`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        recorded.stop("ride-1")
        runCurrent()
        assertEquals(OpenLinkRecordingPhase.FAILED, published.last().phase)
        assertEquals(OpenLinkRecordingState.REASON_NOT_CONNECTED, published.last().reason)
    }

    @Test
    fun `the watch back before the grace never starts the phone`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        advanceTimeBy(60_000)
        watch.reachable = true
        advanceTimeBy(300_000)
        assertEquals(0, source.starts)
    }

    @Test
    fun `the setting off keeps the phone out of it`() = runTest {
        enabled = false
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        advanceTimeBy(400_000)
        assertEquals(0, source.starts)
    }

    @Test
    fun `a phone that cannot record is told once as no gps and the workout goes on`() = runTest {
        source.result = PhoneLocationSource.Start.NO_PERMISSION
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        val before = published.size
        watch.reachable = false
        advanceTimeBy(400_000)
        assertTrue(source.starts >= 1)
        val after = published.drop(before)
        assertEquals(1, after.count { it.reason == OpenLinkRecordingState.REASON_NO_GPS })
        assertTrue(after.all { it.phase == OpenLinkRecordingPhase.RECORDING })
    }

    @Test
    fun `a watch that reports no live figures is never taken over`() = runTest {
        watch.live = false
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        advanceTimeBy(400_000)
        assertEquals(0, source.starts)
    }

    @Test
    fun `switching off while the phone records stops it, and switching on starts a fresh attempt`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        advanceTimeBy(200_000)
        assertEquals(1, source.starts)
        enabled = false
        advanceTimeBy(40_000)
        assertEquals(1, source.stops)
        enabled = true
        advanceTimeBy(300_000)
        assertEquals(2, source.starts)
    }

    @Test
    fun `a service that fails after it started is told as no gps once`() = runTest {
        val recorded = recorded()
        recorded.start(request(), owner)
        runCurrent()
        watch.reachable = false
        advanceTimeBy(200_000)
        source.onFailed!!.invoke()
        source.onFailed!!.invoke()
        assertEquals(1, published.count { it.reason == OpenLinkRecordingState.REASON_NO_GPS })
        assertTrue(source.stops >= 1)
    }
}
