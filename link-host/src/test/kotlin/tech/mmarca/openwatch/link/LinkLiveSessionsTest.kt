package tech.mmarca.openwatch.link

import dagger.Lazy
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.time.Instant
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Test
import tech.mmarca.openlink.OpenLinkDevice
import tech.mmarca.openlink.OpenLinkDeviceKind
import tech.mmarca.openlink.OpenLinkIntegration
import tech.mmarca.openlink.OpenLinkLiveSubscription
import tech.mmarca.openlink.OpenLinkRecordingMode
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingProgress
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkSampleType
import tech.mmarca.openlink.host.OpenLinkCaller
import tech.mmarca.openlink.host.OpenLinkHost
import tech.mmarca.openwatch.data.repository.BleDeviceRepository
import tech.mmarca.openwatch.devices.core.DeviceFamilies
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.RecordingPhase
import tech.mmarca.openwatch.devices.core.RecordingProgress
import tech.mmarca.openwatch.devices.core.ShownRecording
import tech.mmarca.openwatch.domain.model.BleSensorDevice

class LinkLiveSessionsTest {

    @Test
    fun `a streamed start reaches the devices`() {
        val host = mockk<OpenLinkHost>(relaxed = true)
        val devices = mockk<LinkDevices>(relaxed = true)
        val pixel = OpenLinkDevice("pixel", "Pixel", OpenLinkDeviceKind.WATCH, OpenLinkIntegration.WEAROS, supportsRecording = true)
        every { devices.devices } returns MutableStateFlow(listOf(pixel))
        // A scope that never runs: the session is registered and followed, no reading is awaited.
        val sessions = LinkLiveSessions(devices, mockk(relaxed = true), mockk(relaxed = true), Lazy { host }, CoroutineScope(StandardTestDispatcher()))
        val stream = OpenLinkRecordingRequest("stream-1", 8, 1_000L, "pixel", OpenLinkRecordingMode.STREAM)

        sessions.startRecording(stream)

        assertEquals(setOf("stream-1"), sessions.activity.value.keys)
        assertEquals(listOf("pixel"), sessions.activity.value.getValue("stream-1").devices.map { it.id })
    }

    @Test
    fun `a session for every device follows those the workout reads`() {
        val devices = mockk<LinkDevices>(relaxed = true)
        fun sensor(id: String, vararg types: OpenLinkSampleType) =
            OpenLinkDevice(id, id, OpenLinkDeviceKind("SENSOR"), OpenLinkIntegration("BLE_STANDARD"), supportsRecording = true, liveSampleTypes = types.toSet())
        every { devices.devices } returns MutableStateFlow(
            listOf(
                sensor("strap", OpenLinkSampleType.HEART_RATE),
                sensor("meter", OpenLinkSampleType.POWER, OpenLinkSampleType.CYCLING_CADENCE),
                sensor("pod", OpenLinkSampleType.RUNNING_SPEED, OpenLinkSampleType.CADENCE),
            ),
        )
        val sessions = LinkLiveSessions(devices, mockk(relaxed = true), mockk(relaxed = true), Lazy { mockk<OpenLinkHost>(relaxed = true) }, CoroutineScope(StandardTestDispatcher()))

        sessions.startRecording(OpenLinkRecordingRequest("run", 56, 1_000L, null, OpenLinkRecordingMode.STREAM))
        sessions.startRecording(OpenLinkRecordingRequest("ride", 8, 1_000L, null, OpenLinkRecordingMode.STREAM))

        assertEquals(listOf("strap", "pod"), sessions.activity.value.getValue("run").devices.map { it.id })
        assertEquals(listOf("strap", "meter"), sessions.activity.value.getValue("ride").devices.map { it.id })
    }

    @Test
    fun `a session's progress reaches the family of a device that shows another app's workout, nothing before it`() = runTest {
        val host = mockk<OpenLinkHost>(relaxed = true)
        val devices = mockk<LinkDevices>(relaxed = true)
        val band = OpenLinkDevice("band", "Band", OpenLinkDeviceKind.WATCH, OpenLinkIntegration("HUAWEI"), supportsRecording = true)
        every { devices.devices } returns MutableStateFlow(listOf(band))
        val registered = BleSensorDevice(
            id = "band", displayName = "Band", address = "64:79:24:8A:A3:F7", bluetoothName = null, capabilities = emptySet(),
            enabled = true, wheelCircumferenceMm = null, addedAt = Instant.EPOCH,
        )
        val repository = mockk<BleDeviceRepository> { every { this@mockk.devices } returns listOf(registered) }
        val shown = mutableListOf<RecordingProgress>()
        var exerciseType = 0
        val family = object : DeviceFamily {
            override val id = "HUAWEI"
            override fun owns(device: BleSensorDevice) = true
            override fun features(device: BleSensorDevice) = setOf(DeviceFeature.LIVE_HEART_RATE, DeviceFeature.SHOWS_RECORDING)
            override suspend fun forget(device: BleSensorDevice, deleteHistory: Boolean) = Unit
            override suspend fun showRecording(device: BleSensorDevice, recording: ShownRecording) {
                exerciseType = recording.exerciseType
                recording.progress.collect { shown += it }
            }
        }
        val sessions = LinkLiveSessions(devices, repository, DeviceFamilies(mapOf("HUAWEI" to family)), Lazy { host }, backgroundScope)
        sessions.startRecording(OpenLinkRecordingRequest("run-1", 56, 1_000L, null, OpenLinkRecordingMode.STREAM))
        runCurrent()
        assertTrue(shown.isEmpty())

        sessions.progress(OpenLinkRecordingProgress("run-1", 2_000, OpenLinkRecordingPhase.RECORDING, 1, distanceMetres = 3.0))
        sessions.progress(OpenLinkRecordingProgress("other", 2_000, OpenLinkRecordingPhase.RECORDING, 9))
        runCurrent()
        sessions.progress(OpenLinkRecordingProgress("run-1", 3_000, OpenLinkRecordingPhase.PAUSED, 2))
        runCurrent()

        assertEquals(56, exerciseType)
        assertEquals(listOf(RecordingPhase.RUNNING to 1L, RecordingPhase.PAUSED to 2L), shown.map { it.phase to it.elapsedSeconds })
        assertEquals(3.0, shown.first().distanceMetres)
    }

    @Test
    fun `heart rate out of Health Connect reaches only an app that may read heart rate there itself`() {
        val devices = mockk<LinkDevices>(relaxed = true)
        // Both are in Health Connect already; only the earbuds' comes out of it.
        val strap = OpenLinkDevice(
            "strap", "Strap", OpenLinkDeviceKind("SENSOR"), OpenLinkIntegration("BLE_STANDARD"),
            supportsRecording = true,
            liveSampleTypes = setOf(OpenLinkSampleType.HEART_RATE),
            storedLiveSampleTypes = setOf(OpenLinkSampleType.HEART_RATE),
        )
        val earbuds = OpenLinkDevice(
            "earbuds", "AirPods Pro", OpenLinkDeviceKind("EARBUDS"), OpenLinkIntegration("LIBREPODS"),
            supportsRecording = true,
            liveSampleTypes = setOf(OpenLinkSampleType.HEART_RATE),
            storedLiveSampleTypes = setOf(OpenLinkSampleType.HEART_RATE),
        )
        every { devices.devices } returns MutableStateFlow(listOf(strap, earbuds))
        val rows = listOf("strap", "earbuds").map { id ->
            BleSensorDevice(id = id, displayName = id, address = id, bluetoothName = null, capabilities = emptySet(), enabled = true, wheelCircumferenceMm = null, addedAt = Instant.EPOCH)
        }
        val repository = mockk<BleDeviceRepository> { every { this@mockk.devices } returns rows }
        val features = mapOf(
            "strap" to setOf(DeviceFeature.LIVE_HEART_RATE, DeviceFeature.LIVE_HEART_RATE_WRITTEN),
            "earbuds" to setOf(DeviceFeature.LIVE_HEART_RATE, DeviceFeature.LIVE_HEART_RATE_STORED),
        )
        val families = mockk<DeviceFamilies> {
            every { of(any()) } answers {
                val row = firstArg<BleSensorDevice>()
                mockk<DeviceFamily> { every { features(row) } returns features.getValue(row.id) }
            }
        }
        val sessions = LinkLiveSessions(devices, repository, families, Lazy { mockk<OpenLinkHost>(relaxed = true) }, CoroutineScope(StandardTestDispatcher()))

        sessions.subscribe(OpenLinkLiveSubscription("no-grant"))
        sessions.subscribe(OpenLinkLiveSubscription("granted"), callerReads = setOf(OpenLinkSampleType.HEART_RATE))

        assertEquals(listOf("strap"), sessions.activity.value.getValue("no-grant").devices.map { it.id })
        assertEquals(listOf("strap", "earbuds"), sessions.activity.value.getValue("granted").devices.map { it.id })
    }

    @Test
    fun `an app's Health Connect reads are what Android granted it`() {
        val heartRate = "android.permission.health.READ_HEART_RATE"
        val reads = LinkHealthReads { permission, packageName -> packageName == "tech.mmarca.openvitals" && permission == heartRate }

        assertEquals(setOf(OpenLinkSampleType.HEART_RATE), reads.of(OpenLinkCaller(10_123, "tech.mmarca.openvitals", "ab")))
        assertEquals(emptySet<OpenLinkSampleType>(), reads.of(OpenLinkCaller(10_124, "com.example.other", "cd")))
    }
}
