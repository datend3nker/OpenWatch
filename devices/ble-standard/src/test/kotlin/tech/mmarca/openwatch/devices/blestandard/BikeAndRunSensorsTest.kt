package tech.mmarca.openwatch.devices.blestandard

import io.mockk.mockk
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.data.repository.FakeHealthRecordStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.LiveReadingKind
import tech.mmarca.openwatch.devices.core.measure.DeviceMeasurementSink
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorCapability

/**
 * A bike's sensors and a foot pod from the add flow to the live readings a recording takes: they
 * pair as sensors with the profiles their GATT tables have, and stream speed, distance, cadence
 * and power in the units OpenLink carries, with nothing written to Health Connect.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BikeAndRunSensorsTest {

    private val registry = FakeDeviceRegistry()
    private val state = FakeDeviceStateRepository()
    private val store = FakeHealthRecordStore()
    private val radio = FakeProfileRadio()
    private var clock = Instant.parse("2026-12-21T09:00:00Z")

    private fun TestScope.family(): StandardDeviceFamily {
        val sink = DeviceMeasurementSink(registry, state, store, mockk(relaxed = true), mapOf(StandardProfiles.FAMILY_ID to StandardMeasurementRecords())) { clock }
        val zone = { ZoneId.of("Europe/Madrid") }
        val stream = LiveSensorStream(radio, sink, registry, backgroundScope, { clock }, zone)
        val collector = MeasurementCollector(radio, sink, registry, state, backgroundScope, { clock }, zone)
        return StandardDeviceFamily(registry, state, stream, FakeWatchPairing(), collector, radio)
    }

    private fun scanned(name: String, vararg services: Int) = BleDiscoveredDevice(
        address = "D4:1A:22:07:6B:10",
        name = name,
        rssi = -58,
        suggestedCapabilities = emptySet(),
        advertisedServiceUuids = services.map { StandardProfiles.sigUuid(it).toString() }.toSet(),
    )

    @Test
    fun `a power meter that is also a speed sensor pairs with both, though it advertises one`() = runTest {
        radio.has(LiveProfile.CYCLING_POWER.service, LiveProfile.CYCLING_POWER.measurement)
        radio.has(LiveProfile.CYCLING_SPEED_CADENCE.service, LiveProfile.CYCLING_SPEED_CADENCE.measurement)
        val family = family()
        val meter = scanned("Hub", 0x1818)

        assertEquals(BleDeviceKind.SENSOR, family.claim(meter))
        family.pair(meter, "Hub")

        val device = registry.devices.single()
        assertEquals(
            setOf(
                BleSensorCapability.CYCLING_POWER,
                BleSensorCapability.CYCLING_CADENCE,
                BleSensorCapability.CYCLING_SPEED_DISTANCE,
            ),
            device.capabilities,
        )
        assertEquals(
            setOf(DeviceFeature.LIVE_POWER, DeviceFeature.LIVE_CYCLING_CADENCE, DeviceFeature.LIVE_CYCLING_SPEED),
            family.features(device),
        )
    }

    @Test
    fun `a sensor out of reach at pairing keeps what it advertises`() = runTest {
        radio.failure = IllegalStateException("out of range")
        val family = family()

        family.pair(scanned("Pod", 0x1814), "Pod")

        assertEquals(setOf(BleSensorCapability.RUNNING_SPEED_CADENCE), registry.devices.single().capabilities)
    }

    @Test
    fun `a speed and cadence sensor streams speed, the distance the wheel turned and the crank's cadence`() = runTest(UnconfinedTestDispatcher()) {
        radio.has(LiveProfile.CYCLING_SPEED_CADENCE.service, LiveProfile.CYCLING_SPEED_CADENCE.measurement)
        val family = family()
        family.pair(scanned("Combo", 0x1816), "Combo")
        val device = registry.devices.single()
        registry.updateDevice(device.id, wheelCircumferenceMm = 2_000)
        val seen = mutableListOf<LiveReading>()

        backgroundScope.launch { family.liveReadings(registry.devices.single()).collect { seen += it } }
        val measurement = LiveProfile.CYCLING_SPEED_CADENCE.measurement
        assertEquals(listOf(measurement to false), radio.links.last().enabled)
        // Wheel 100 at 0, crank 50 at 0; then 5 wheel turns and 2 crank turns in one second.
        radio.send(measurement, 0x03, 100, 0, 0, 0, 0x00, 0x00, 50, 0, 0x00, 0x00)
        radio.send(measurement, 0x03, 105, 0, 0, 0, 0x00, 0x04, 52, 0, 0x00, 0x04)

        assertEquals(
            listOf(
                LiveReadingKind.CYCLING_SPEED to 10.0,
                LiveReadingKind.CYCLING_DISTANCE to 10.0,
                LiveReadingKind.CYCLING_CADENCE to 120.0,
            ),
            seen.map { it.kind to it.value },
        )

        // A new circumference counts from the next turn, with the stream still running.
        registry.updateDevice(device.id, wheelCircumferenceMm = 1_000)
        seen.clear()
        radio.send(measurement, 0x01, 110, 0, 0, 0, 0x00, 0x08)
        assertEquals(listOf(LiveReadingKind.CYCLING_SPEED to 5.0, LiveReadingKind.CYCLING_DISTANCE to 5.0), seen.map { it.kind to it.value })
        assertTrue("a bike's sensor writes nothing to Health Connect", store.stored.isEmpty())
    }

    @Test
    fun `a power meter streams watts and its crank's cadence`() = runTest(UnconfinedTestDispatcher()) {
        radio.has(LiveProfile.CYCLING_POWER.service, LiveProfile.CYCLING_POWER.measurement)
        val family = family()
        family.pair(scanned("Meter", 0x1818), "Meter")
        val seen = mutableListOf<LiveReading>()

        backgroundScope.launch { family.liveReadings(registry.devices.single()).collect { seen += it } }
        val power = LiveProfile.CYCLING_POWER.measurement
        radio.send(power, 0x20, 0x00, 0xFA, 0x00, 80, 0, 0x00, 0x00)
        radio.send(power, 0x20, 0x00, 0x04, 0x01, 81, 0, 0x00, 0x04)

        assertEquals(
            listOf(LiveReadingKind.POWER to 250.0, LiveReadingKind.POWER to 260.0, LiveReadingKind.CYCLING_CADENCE to 60.0),
            seen.map { it.kind to it.value },
        )
    }

    @Test
    fun `a foot pod streams its speed and steps a minute`() = runTest(UnconfinedTestDispatcher()) {
        radio.has(LiveProfile.RUNNING_SPEED_CADENCE.service, LiveProfile.RUNNING_SPEED_CADENCE.measurement)
        val family = family()
        family.pair(scanned("TICKR X 0A1B", 0x1814), "Pod")
        val pod = registry.devices.single()
        val seen = mutableListOf<LiveReading>()

        backgroundScope.launch { family.liveReadings(pod).collect { seen += it } }
        radio.send(LiveProfile.RUNNING_SPEED_CADENCE.measurement, 0x00, 0x00, 0x03, 0xB4)

        // 3 m/s, and the TICKR X's 180 falls are 90 steps.
        assertEquals(listOf(LiveReadingKind.RUNNING_SPEED to 3.0, LiveReadingKind.CADENCE to 90.0), seen.map { it.kind to it.value })
        assertEquals(setOf(DeviceFeature.LIVE_RUNNING_SPEED, DeviceFeature.LIVE_CADENCE), family.features(pod))
    }
}
