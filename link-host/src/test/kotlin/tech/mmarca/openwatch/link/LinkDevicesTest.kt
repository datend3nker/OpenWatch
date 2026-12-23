package tech.mmarca.openwatch.link

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openlink.OpenLinkConnection
import tech.mmarca.openlink.OpenLinkDeviceKind
import tech.mmarca.openlink.OpenLinkIntegration
import tech.mmarca.openlink.OpenLinkSampleType
import tech.mmarca.openlink.OpenLinkRecordingFeature
import tech.mmarca.openlink.OpenLinkSyncResult
import tech.mmarca.openwatch.devices.core.DeviceFamilies
import tech.mmarca.openwatch.devices.core.DeviceFamily
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.FakeDeviceFamily
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SkipReason
import tech.mmarca.openwatch.devices.core.sync.SkippedSeries
import tech.mmarca.openwatch.devices.core.sync.SyncAttempt
import tech.mmarca.openwatch.devices.core.sync.SyncFailure
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleSensorCapability
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration

class LinkDevicesTest {

    private val now = Instant.parse("2026-11-08T08:00:00Z")

    private val garmin = FakeDeviceFamily(
        "GARMIN",
        setOf(DeviceFeature.SYNC, DeviceFeature.FIND, DeviceFeature.LIVE_HEART_RATE, DeviceFeature.LIVE_STEPS),
    ) { it.kind != BleDeviceKind.SENSOR && (it.integration == DeviceIntegration.GARMIN || it.integration == null) }
    private val wearOs = FakeDeviceFamily("WEAROS", setOf(DeviceFeature.SYNC, DeviceFeature.LIVE_HEART_RATE)) {
        it.kind == BleDeviceKind.WATCH && it.integration == DeviceIntegration.WEAROS
    }
    private val xiaomi = FakeDeviceFamily("XIAOMI", emptySet()) { it.kind == BleDeviceKind.SCALE && it.integration == DeviceIntegration.XIAOMI }
    private val families = DeviceFamilies(mapOf("GARMIN" to garmin, "WEAROS" to wearOs, "XIAOMI" to xiaomi))

    private fun device(
        id: String,
        kind: BleDeviceKind,
        integration: DeviceIntegration? = null,
        capabilities: Set<BleSensorCapability> = emptySet(),
    ) = BleSensorDevice(
        id = id,
        displayName = id,
        address = "AA:BB:CC:DD:EE:0${id.length}",
        bluetoothName = id,
        capabilities = capabilities,
        enabled = true,
        wheelCircumferenceMm = null,
        batteryPercent = 80,
        batteryUpdatedAt = now,
        addedAt = now,
        kind = kind,
        integration = integration,
        lastSyncedAt = now,
    )

    @Test
    fun `watches and the scale are listed, a plain sensor is not`() {
        val devices = linkDevices(
            registered = listOf(
                device("venu", BleDeviceKind.WATCH, DeviceIntegration.GARMIN),
                device("pixel", BleDeviceKind.WATCH, DeviceIntegration.WEAROS),
                device("strap", BleDeviceKind.SENSOR, capabilities = setOf(BleSensorCapability.HEART_RATE)),
                device("bathroom", BleDeviceKind.SCALE, DeviceIntegration.XIAOMI),
            ),
            syncingDeviceIds = setOf("venu"),
            families = families,
            connections = mapOf("pixel" to true, "bathroom" to true),
        )

        // The scale goes by its registry id too: its address stays on the phone.
        assertEquals(listOf("venu", "pixel", "bathroom"), devices.map { it.id })
        val garmin = devices[0]
        assertEquals(OpenLinkIntegration.GARMIN, garmin.integration)
        assertTrue(garmin.syncing)
        assertEquals(80, garmin.batteryPercent)
        assertEquals(now.toEpochMilli(), garmin.lastSyncedAtMillis)
        assertEquals(setOf(OpenLinkSampleType.HEART_RATE, OpenLinkSampleType.STEPS), garmin.liveSampleTypes)
        assertEquals(OpenLinkConnection.CONNECTED, devices[1].connection)
        // A RECORD start is refused (LinkLiveSessions) until a watch can record one, so none is offered it.
        assertTrue(devices.all { it.recordingFeatures.isEmpty() })
        assertEquals(setOf(OpenLinkSampleType.HEART_RATE), devices[1].liveSampleTypes)
        val scale = devices[2]
        assertEquals(OpenLinkDeviceKind.SCALE, scale.kind)
        assertEquals(OpenLinkIntegration.XIAOMI, scale.integration)
        assertEquals(OpenLinkConnection.CONNECTED, scale.connection)
        assertEquals(false, scale.supportsSync)
        assertEquals(false, scale.supportsRecording)
    }

    @Test
    fun `a legacy watch entry without an integration counts as Garmin`() {
        val devices = linkDevices(listOf(device("fenix", BleDeviceKind.WATCH)), emptySet(), families, emptyMap())

        assertEquals(OpenLinkIntegration.GARMIN, devices.single().integration)
        assertEquals(OpenLinkConnection.UNKNOWN, devices.single().connection)
    }

    @Test
    fun `a family newer than the contract's constants goes by its own name`() {
        val acme = FakeDeviceFamily("ACME", setOf(DeviceFeature.SYNC)) { it.kind == BleDeviceKind.WATCH }

        val devices = linkDevices(
            listOf(device("band", BleDeviceKind.WATCH)),
            emptySet(),
            DeviceFamilies(mapOf("ACME" to acme)),
            emptyMap(),
        )

        assertEquals("ACME", devices.single().integration.name)
        assertEquals(OpenLinkDeviceKind.WATCH, devices.single().kind)
    }

    @Test
    fun `only a device that streams can be recorded with, whatever its kind`() {
        val acme = FakeDeviceFamily("ACME", emptySet()) { it.integration == DeviceIntegration("ACME") && it.kind != BleDeviceKind.SENSOR }
        val strapFamily = FakeDeviceFamily("STRAPS", setOf(DeviceFeature.LIVE_HEART_RATE)) { it.integration == DeviceIntegration("STRAPS") }

        val devices = linkDevices(
            listOf(
                device("cuff", BleDeviceKind("BLOOD_PRESSURE_MONITOR"), DeviceIntegration("ACME")),
                device("strap", BleDeviceKind.SENSOR, DeviceIntegration("STRAPS")),
            ),
            emptySet(),
            DeviceFamilies(mapOf("ACME" to acme, "STRAPS" to strapFamily)),
            emptyMap(),
        )

        assertEquals("BLOOD_PRESSURE_MONITOR", devices[0].kind.name)
        assertEquals(false, devices[0].supportsRecording)
        assertEquals(true, devices[1].supportsRecording)
        assertEquals(setOf(OpenLinkSampleType.HEART_RATE), devices[1].liveSampleTypes)
        assertTrue(devices[1].storedLiveSampleTypes.isEmpty())
    }

    @Test
    fun `earbuds whose own app stores each heart rate say so, so an app writes no copy`() {
        val earbuds = FakeDeviceFamily("LIBREPODS", setOf(DeviceFeature.LIVE_HEART_RATE, DeviceFeature.LIVE_HEART_RATE_STORED)) {
            it.integration == DeviceIntegration("LIBREPODS")
        }

        val shown = linkDevices(
            listOf(device("AirPods Pro", BleDeviceKind("EARBUDS"), DeviceIntegration("LIBREPODS"))),
            emptySet(),
            DeviceFamilies(mapOf("LIBREPODS" to earbuds)),
            emptyMap(),
        ).single()

        assertEquals("EARBUDS", shown.kind.name)
        assertEquals(true, shown.supportsRecording)
        assertEquals(setOf(OpenLinkSampleType.HEART_RATE), shown.liveSampleTypes)
        assertEquals(setOf(OpenLinkSampleType.HEART_RATE), shown.storedLiveSampleTypes)
    }

    @Test
    fun `a bike's sensors and a foot pod stream their own types, and a strap's written heart rate is stored`() {
        val standard = DeviceIntegration("BLE_STANDARD")
        val features = mapOf(
            "Hub" to setOf(DeviceFeature.LIVE_POWER, DeviceFeature.LIVE_CYCLING_CADENCE, DeviceFeature.LIVE_CYCLING_SPEED),
            "Pod" to setOf(DeviceFeature.LIVE_RUNNING_SPEED, DeviceFeature.LIVE_CADENCE),
            "Strap" to setOf(DeviceFeature.LIVE_HEART_RATE, DeviceFeature.LIVE_HEART_RATE_WRITTEN),
        )
        val sensors = object : DeviceFamily by FakeDeviceFamily("BLE_STANDARD", emptySet(), { it.integration == standard }) {
            override fun features(device: BleSensorDevice) = features.getValue(device.id)
        }

        val (hub, pod, strap) = linkDevices(
            features.keys.map { device(it, BleDeviceKind.SENSOR, standard) },
            emptySet(),
            DeviceFamilies(mapOf("BLE_STANDARD" to sensors)),
            emptyMap(),
        )

        assertEquals(
            setOf(OpenLinkSampleType.POWER, OpenLinkSampleType.CYCLING_CADENCE, OpenLinkSampleType.CYCLING_SPEED, OpenLinkSampleType.CYCLING_DISTANCE),
            hub.liveSampleTypes,
        )
        assertEquals(setOf(OpenLinkSampleType.RUNNING_SPEED, OpenLinkSampleType.CADENCE), pod.liveSampleTypes)
        assertTrue(hub.supportsRecording && pod.supportsRecording)
        assertTrue(hub.storedLiveSampleTypes.isEmpty())
        assertEquals(setOf(OpenLinkSampleType.HEART_RATE), strap.storedLiveSampleTypes)
    }

    @Test
    fun `a device carries how its last sync ended, and when`() {
        val watch = device("Galaxy Watch8", BleDeviceKind.WATCH, DeviceIntegration.WEAROS)
        val attempt = SyncAttempt(DeviceSyncResult.Failed(SyncFailure.Interrupted), atMillis = 1_234L)
        val shown = linkDevices(listOf(watch), emptySet(), families, emptyMap(), mapOf(watch.id to attempt)).single()
        assertEquals(OpenLinkSyncResult.INTERRUPTED, shown.lastSyncResult)
        assertEquals(1_234L, shown.lastSyncAttemptAtMillis)
        assertNull(linkDevices(listOf(watch), emptySet(), families, emptyMap()).single().lastSyncResult)
    }

    @Test
    fun `a missing grant, also for a series left out, is permission missing, and out of reach is disconnected`() {
        val leftOut = DeviceSyncResult.Succeeded(skipped = setOf(SkippedSeries(HealthSeries.STEPS, SkipReason.PERMISSION)))
        assertEquals(OpenLinkSyncResult.PERMISSION_MISSING, linkSyncResult(leftOut))
        assertEquals(OpenLinkSyncResult.SUCCEEDED, linkSyncResult(DeviceSyncResult.Succeeded(skipped = setOf(SkippedSeries(HealthSeries.SKIN_TEMPERATURE, SkipReason.NO_BASELINE)))))
        // A run that stopped at its budget fetched what it was asked to; the rest follows with the next run.
        assertEquals(OpenLinkSyncResult.SUCCEEDED, linkSyncResult(DeviceSyncResult.Succeeded(moreRemains = true)))
        assertEquals(OpenLinkSyncResult.INTERRUPTED, linkSyncResult(DeviceSyncResult.Failed(SyncFailure.Interrupted)))
        assertEquals(OpenLinkSyncResult.PERMISSION_MISSING, linkSyncResult(DeviceSyncResult.Failed(SyncFailure.HealthConnectPermission)))
        assertEquals(OpenLinkSyncResult.DISCONNECTED, linkSyncResult(DeviceSyncResult.Failed(SyncFailure.Unreachable)))
        assertEquals(OpenLinkSyncResult.FAILED, linkSyncResult(DeviceSyncResult.Failed(SyncFailure.RadioBusy)))
    }

    @Test
    fun `a watch that records a workout for an app offers its sports, and GPS only when its last hello said it has it`() {
        val watch = device("Galaxy Watch8", BleDeviceKind.WATCH, DeviceIntegration.WEAROS)
        val plain = linkDevices(listOf(watch), emptySet(), families, emptyMap(), recordedExerciseTypes = { setOf(8, 56) }).single()
        assertEquals(setOf(8, 56), plain.exerciseTypes)
        assertEquals(setOf(OpenLinkRecordingFeature.HEART_RATE, OpenLinkRecordingFeature.PAUSE, OpenLinkRecordingFeature.AUTO_PAUSE), plain.recordingFeatures)
        val withGps = linkDevices(listOf(watch), emptySet(), families, emptyMap(), recordedExerciseTypes = { setOf(8) }, recordsRoute = { true }).single()
        assertTrue(OpenLinkRecordingFeature.GPS in withGps.recordingFeatures)
        assertTrue(linkDevices(listOf(watch), emptySet(), families, emptyMap()).single().recordingFeatures.isEmpty())
    }

    @Test
    fun `live figures and a lap are advertised only for a watch that announced them`() {
        val watch = device("Galaxy Watch8", BleDeviceKind.WATCH, DeviceIntegration.WEAROS)
        fun features(live: Boolean, lap: Boolean) = linkDevices(
            listOf(watch), emptySet(), families, emptyMap(),
            recordedExerciseTypes = { setOf(8) }, reportsLive = { live }, takesLap = { lap },
        ).single().recordingFeatures

        assertFalse(OpenLinkRecordingFeature.LIVE_METRICS in features(live = false, lap = false) || OpenLinkRecordingFeature.LAP in features(live = false, lap = false))
        assertTrue(OpenLinkRecordingFeature.LIVE_METRICS in features(live = true, lap = false))
        assertFalse(OpenLinkRecordingFeature.LAP in features(live = true, lap = false))
        assertTrue(OpenLinkRecordingFeature.LAP in features(live = false, lap = true))
        assertFalse(OpenLinkRecordingFeature.LIVE_METRICS in features(live = false, lap = true))
        // A device that records no workout for an app offers neither.
        assertTrue(linkDevices(listOf(watch), emptySet(), families, emptyMap(), reportsLive = { true }, takesLap = { true }).single().recordingFeatures.isEmpty())
    }
}
