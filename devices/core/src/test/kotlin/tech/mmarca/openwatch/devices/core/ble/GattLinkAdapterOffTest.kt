package tech.mmarca.openwatch.devices.core.ble

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Bluetooth turning off sends a GATT client no callback: the stack unregisters it. Seen on a
 * Pixel 6 Pro with a vívoactive 5, where the held link then counted as up for good.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GattLinkAdapterOffTest {

    private val peripheralAddress = "AA:BB:CC:DD:EE:FF"
    private val gatt = mockk<BluetoothGatt>(relaxed = true)
    private val device = mockk<BluetoothDevice>(relaxed = true)
    private val adapter = mockk<BluetoothAdapter> {
        every { isEnabled } returns true
        every { getRemoteDevice(peripheralAddress) } returns device
    }
    private val adapterWatch = slot<BroadcastReceiver>()
    private val context = mockk<Context>(relaxed = true) {
        every { getSystemService(Context.BLUETOOTH_SERVICE) } returns
            mockk<BluetoothManager> { every { this@mockk.adapter } returns this@GattLinkAdapterOffTest.adapter }
        every { registerReceiver(capture(adapterWatch), any()) } returns null
    }

    private fun adapterState(state: Int) = Intent(BluetoothAdapter.ACTION_STATE_CHANGED)
        .putExtra(BluetoothAdapter.EXTRA_STATE, state)

    @Test
    fun `Bluetooth turning off drops an open link, and says so once`() = runTest {
        val callback = slot<BluetoothGattCallback>()
        every { device.connectGatt(any(), any(), capture(callback), any<Int>()) } answers {
            launch { callback.captured.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED) }
            gatt
        }
        var lost = 0
        val link = GattLink(context, peripheralAddress, onLost = { lost++ })
        val drops = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            link.onDisconnected.collect { drops += it }
        }
        link.dial(link.peripheral())

        adapterWatch.captured.onReceive(context, adapterState(BluetoothAdapter.STATE_TURNING_OFF))
        adapterWatch.captured.onReceive(context, adapterState(BluetoothAdapter.STATE_OFF))
        // The stack's own late report, if one ever comes, is not news either.
        callback.captured.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_DISCONNECTED)
        runCurrent()

        assertEquals(listOf("Bluetooth turned off"), drops)
        assertTrue("the owner tears its transport down", lost > 0)
    }

    @Test
    fun `Bluetooth turning on is not a drop`() = runTest {
        val callback = slot<BluetoothGattCallback>()
        every { device.connectGatt(any(), any(), capture(callback), any<Int>()) } answers {
            launch { callback.captured.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED) }
            gatt
        }
        var lost = 0
        val link = GattLink(context, peripheralAddress, onLost = { lost++ })
        link.dial(link.peripheral())

        adapterWatch.captured.onReceive(context, adapterState(BluetoothAdapter.STATE_TURNING_ON))
        adapterWatch.captured.onReceive(context, adapterState(BluetoothAdapter.STATE_ON))

        assertEquals(0, lost)
    }

    @Test
    fun `closing the link stops watching the adapter`() = runTest {
        val callback = slot<BluetoothGattCallback>()
        every { device.connectGatt(any(), any(), capture(callback), any<Int>()) } answers {
            launch { callback.captured.onConnectionStateChange(gatt, BluetoothGatt.GATT_SUCCESS, BluetoothProfile.STATE_CONNECTED) }
            gatt
        }
        val link = GattLink(context, peripheralAddress)
        link.dial(link.peripheral())

        link.close()

        verify(exactly = 1) { context.unregisterReceiver(adapterWatch.captured) }
    }
}
