package tech.mmarca.openwatch.sensors.ble

import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.ParcelUuid
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.devices.core.DeviceClassification
import tech.mmarca.openwatch.devices.core.DeviceClassifier
import tech.mmarca.openwatch.devices.core.RadioLeaseRegistry
import tech.mmarca.openwatch.devices.core.ble.BleScanner
import tech.mmarca.openwatch.devices.core.ble.BleUuids
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.DeviceIntegration

/**
 * The discovery scans: the one the chip filters by service, and the Pair a watch sheet's, which
 * hears every advertisement and lists what a family claims. A HUAWEI Band 9 in pairing mode
 * advertises its name and no service of its own, and so was never listed (reported on 0.10.0).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BleSensorCoordinatorScanTest {

    private val filters = slot<List<ScanFilter>>()
    private val callback = slot<ScanCallback>()
    private val scanner = mockk<BleScanner>(relaxed = true) {
        every { startDiscovery(capture(filters), capture(callback)) } returns true
    }

    /** A family that knows its bands by name, as Huawei's does. */
    private val byName = DeviceClassifier { device ->
        DeviceClassification(integration = DeviceIntegration("BAND"), kind = BleDeviceKind.WATCH).takeIf { device.name?.startsWith("HUAWEI Band") == true }
    }
    private val context = ApplicationProvider.getApplicationContext<Context>().also {
        shadowOf(it.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
    }
    private val coordinator = BleSensorCoordinator(
        context,
        scanClassifiers = emptyList(),
        deviceClassifiers = listOf(byName),
        radioLeases = mockk<RadioLeaseRegistry>(relaxed = true),
        scanner = scanner,
    )

    private fun advertisement(address: String, advertisedName: String?, services: List<ParcelUuid>? = null): ScanResult {
        val device = mockk<BluetoothDevice> {
            every { this@mockk.address } returns address
            // Never seen before: the system keeps no name for it.
            every { name } returns null
        }
        val record = mockk<ScanRecord> {
            every { serviceUuids } returns services
            every { deviceName } returns advertisedName
            every { manufacturerSpecificData } returns null
        }
        return mockk {
            every { this@mockk.device } returns device
            every { scanRecord } returns record
            every { rssi } returns -60
        }
    }

    @Test
    fun `the watch scan hears every advertisement and lists a band its family knows by name, and what carries a service looked for`() {
        coordinator.startScan(showAllDevices = false, claimed = true)

        assertTrue(filters.captured.isEmpty())
        callback.captured.onScanResult(1, advertisement("80:CC:12:00:00:01", "HUAWEI Band 9-34D"))
        callback.captured.onScanResult(1, advertisement("AA:00:00:00:00:02", "Some speaker"))
        callback.captured.onScanResult(1, advertisement("AA:00:00:00:00:03", null))
        callback.captured.onScanResult(1, advertisement("AA:00:00:00:00:04", "Strap", listOf(ParcelUuid(BleUuids.HEART_RATE.serviceUuid))))

        val listed = coordinator.discoveredDevices.value
        assertEquals(setOf("80:CC:12:00:00:01", "AA:00:00:00:00:04"), listed.map { it.address }.toSet())
        assertEquals("HUAWEI Band 9-34D", listed.first { it.address == "80:CC:12:00:00:01" }.name)
        assertEquals(BleDeviceKind.WATCH, coordinator.classifyDiscoveredDevice(listed.first { it.address == "80:CC:12:00:00:01" }).kind)
    }

    @Test
    fun `a scan for sensors is still filtered by the chip, to the services looked for`() {
        coordinator.startScan(serviceUuids = listOf(BleUuids.HEART_RATE.serviceUuid))

        assertEquals(listOf(ParcelUuid(BleUuids.HEART_RATE.serviceUuid)), filters.captured.map { it.serviceUuid })
        // What the chip let through is listed as it comes.
        callback.captured.onScanResult(1, advertisement("AA:00:00:00:00:04", "Strap", listOf(ParcelUuid(BleUuids.HEART_RATE.serviceUuid))))
        assertEquals(listOf("AA:00:00:00:00:04"), coordinator.discoveredDevices.value.map { it.address })
    }
}
