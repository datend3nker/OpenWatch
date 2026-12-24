package tech.mmarca.openwatch.devices.librepods

import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.devices.core.DeviceFeature
import tech.mmarca.openwatch.devices.core.DevicePairingResult
import tech.mmarca.openwatch.devices.core.PairingFailure
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** A pair of earbuds from the add flow to its registry row: a bond LibrePods reaches, added only with LibrePods there. */
class LibrePodsDeviceFamilyTest {

    private val registry = FakeDeviceRegistry()
    private var installed = true
    private val family = LibrePodsDeviceFamily(registry, mockk(relaxed = true)) { installed }

    private fun bonded(services: Set<String> = setOf(LibrePods.ACCESSORY_SERVICE, A2DP_SINK)) = BleDiscoveredDevice(
        address = "AA:BB:CC:DD:EE:FF",
        name = "AirPods Pro",
        rssi = null,
        suggestedCapabilities = emptySet(),
        classicServiceUuids = services,
    )

    @Test
    fun `a bond that lists the accessory service is a pair of earbuds, and any other is not`() {
        assertEquals(LibrePods.EARBUDS, family.claim(bonded()))
        assertNull(family.claim(bonded(services = setOf(A2DP_SINK))))
        assertTrue(family.scanServiceUuids.isEmpty())
    }

    @Test
    fun `the earbuds are added as a row that names them, with no capability to connect to`() = runTest {
        val result = family.pair(bonded(), "My AirPods")

        val row = registry.devices.single()
        assertEquals(DevicePairingResult.Paired(row.id), result)
        assertEquals("My AirPods", row.displayName)
        assertEquals(LibrePods.EARBUDS, row.kind)
        assertEquals(LibrePods.INTEGRATION, row.integration)
        assertTrue(row.capabilities.isEmpty())
        assertTrue(family.owns(row))
        assertEquals(setOf(DeviceFeature.LIVE_HEART_RATE, DeviceFeature.LIVE_HEART_RATE_STORED), family.features(row))
    }

    @Test
    fun `without LibrePods nothing is added`() = runTest {
        installed = false

        assertEquals(DevicePairingResult.Failed(PairingFailure.APP_MISSING), family.pair(bonded(), "My AirPods"))
        assertTrue(registry.devices.isEmpty())
    }

    private companion object {
        const val A2DP_SINK = "0000110b-0000-1000-8000-00805f9b34fb"
    }
}
