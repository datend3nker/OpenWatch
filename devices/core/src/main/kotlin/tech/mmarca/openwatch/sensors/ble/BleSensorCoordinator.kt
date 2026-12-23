package tech.mmarca.openwatch.sensors.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.HandlerThread
import android.os.Build
import android.os.ParcelUuid
import android.os.Parcelable
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.util.forEach
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import tech.mmarca.openwatch.devices.core.DeviceClassification
import tech.mmarca.openwatch.devices.core.DeviceClassifier
import tech.mmarca.openwatch.devices.core.DeviceScanClassifier
import tech.mmarca.openwatch.devices.core.classifyDevice
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorCapability

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tech.mmarca.openwatch.devices.core.ble.BleScanner
import tech.mmarca.openwatch.devices.core.ble.BleUuids
import tech.mmarca.openwatch.devices.core.withRadioLease
import tech.mmarca.openwatch.devices.core.RadioLeaseBusyException
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.devices.core.RadioLeaseRegistry
import tech.mmarca.openwatch.core.performance.DefaultDispatcherProvider
import tech.mmarca.openwatch.core.performance.DispatcherProvider

/**
 * The BLE discovery scan the add-a-device flows use: what is advertising, what is
 * bonded, and which integration claims each. OpenVitals' coordinator also
 * streams live sensors into a recording; OpenWatch records nothing, so that
 * half stayed behind: a family that streams a sensor live does it on its own link.
 */
@Singleton
class BleSensorCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    /** Scan-time evidence that a device speaks an integration's sync service. */
    private val scanClassifiers: List<@JvmSuppressWildcards DeviceScanClassifier>,
    /** The `(integration, kind)` verdicts, strongest first; bound in `di/DevicesModule`. */
    private val deviceClassifiers: List<@JvmSuppressWildcards DeviceClassifier>,
    private val radioLeases: RadioLeaseRegistry,
    private val scanner: BleScanner,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
) {
    private val bleThread = HandlerThread("OpenWatchBle").apply { start() }
    private val bleHandler = Handler(bleThread.looper)
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter

    private val _discoveredDevices = MutableStateFlow<List<BleDiscoveredDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<BleDiscoveredDevice>> = _discoveredDevices.asStateFlow()

    private var scanCallback: ScanCallback? = null
    private var sdpReceiver: BroadcastReceiver? = null
    private var inquiryReceiver: BroadcastReceiver? = null
    private val scanResults = ConcurrentHashMap<String, BleDiscoveredDevice>()

    /** In a scan that lists what a family claims: the services that list an advertisement by themselves. Null in any other scan. */
    @Volatile
    private var claimedScanServices: Set<UUID>? = null

    /**
     * Scans for the devices that advertise one of [serviceUuids] (the watches' and the live
     * sensors' by default), or every device with [showAllDevices], and lists the bonded ones.
     *
     * With [claimed], the scan of the Pair a watch sheet, every advertisement is heard and one is
     * listed when it carries one of [serviceUuids] or a family claims it as more than a plain
     * sensor. A family may know its watches by name alone: a Huawei band on BLE (a Band 9) names
     * itself and advertises no service of its own, so a scan the chip filters by service never
     * hears it.
     */
    @SuppressLint("MissingPermission")
    fun startScan(showAllDevices: Boolean = false, serviceUuids: Collection<UUID> = BleUuids.SCAN_SERVICE_UUIDS, claimed: Boolean = false) {
        stopScan()
        scanResults.clear()
        publishScanResults()
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return

        claimedScanServices = serviceUuids.toSet().takeIf { claimed && !showAllDevices }
        val filters = if (showAllDevices || claimed) {
            emptyList()
        } else {
            serviceUuids.map { serviceUuid ->
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(serviceUuid))
                    .build()
            }
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                addScanResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { addScanResult(it) }
            }
        }
        scanCallback = callback
        // A revoked grant must not crash the add-device flow: the scanner says no instead.
        if (!scanner.startDiscovery(filters, callback)) {
            scanCallback = null
            return
        }
        val bonded = bondedDevices()
        bonded.forEach { device ->
            scanResults.putIfAbsent(
                device.address.uppercase(),
                BleDiscoveredDevice(
                    address = device.address.uppercase(),
                    name = device.name,
                    rssi = null,
                    suggestedCapabilities = emptySet(),
                    classicServiceUuids = device.uuids.toUuidStrings(),
                ),
            )
        }
        publishScanResults()
        refreshBondedServices(bonded)
        if (!showAllDevices) startInquiry(adapter)
    }

    /**
     * A Classic inquiry beside the BLE scan, for the watches a family reaches over Classic
     * Bluetooth that advertise nothing over BLE until they are bonded (a Huawei band in pairing
     * mode). Only a device some family claims as a watch is listed: an inquiry also finds every
     * headset and speaker in reach.
     */
    @SuppressLint("MissingPermission")
    private fun startInquiry(adapter: BluetoothAdapter) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = intent.parcelable<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                val name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: runCatching { device.name }.getOrNull()
                val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt().takeIf { it != Short.MIN_VALUE.toInt() }
                addInquiryResult(device.address.uppercase(), name, rssi)
            }
        }
        inquiryReceiver = receiver
        ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothDevice.ACTION_FOUND), ContextCompat.RECEIVER_EXPORTED)
        try {
            adapter.startDiscovery()
        } catch (error: SecurityException) {
            Log.w(TAG, "Classic inquiry refused", error)
        }
    }

    private fun addInquiryResult(address: String, name: String?, rssi: Int?) {
        val found = BleDiscoveredDevice(address = address, name = name, rssi = rssi, suggestedCapabilities = emptySet(), foundOverClassic = true)
        if (classifyDiscoveredDevice(found) == DeviceClassification.SENSOR) return
        // A bond or an advertisement already listed keeps what it said; the inquiry adds that Classic reaches it.
        scanResults.merge(address, found) { existing, _ ->
            existing.copy(name = existing.name ?: name, rssi = existing.rssi ?: rssi, foundOverClassic = true)
        }
        publishScanResults()
    }

    /**
     * The bond's service list is cached from pairing, before any app on the
     * device listened. A fresh SDP query lets a classifier see the services
     * running now. Only unclaimed dual-mode bonds are paged: one a classifier
     * already claims (a Garmin, a known smartwatch name) gains nothing, and
     * audio/video, peripheral and imaging bonds never run the app.
     */
    @SuppressLint("MissingPermission")
    private fun refreshBondedServices(bonded: List<BluetoothDevice>) {
        val candidates = bonded.filter {
            it.type == BluetoothDevice.DEVICE_TYPE_DUAL &&
                it.bluetoothClass?.majorDeviceClass !in NeverRunsTheApp &&
                scanResults[it.address.uppercase()]
                    ?.let(::classifyDiscoveredDevice) == DeviceClassification.SENSOR
        }
        if (candidates.isEmpty()) return
        // A restarted scan registers afresh; the old receiver must not leak.
        sdpReceiver?.let { old -> runCatching { context.unregisterReceiver(old) } }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val device = intent.parcelable<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                val uuids = intent.parcelableArray(BluetoothDevice.EXTRA_UUID)
                    ?.filterIsInstance<ParcelUuid>()
                    ?.toTypedArray()
                    .toUuidStrings()
                if (uuids.isEmpty()) return
                // Atomic per key: an advertisement for the same device lands on the scan thread.
                scanResults.computeIfPresent(device.address.uppercase()) { _, existing ->
                    existing.copy(classicServiceUuids = existing.classicServiceUuids + uuids)
                } ?: return
                publishScanResults()
            }
        }
        sdpReceiver = receiver
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(BluetoothDevice.ACTION_UUID),
            ContextCompat.RECEIVER_EXPORTED,
        )
        candidates.forEach { device ->
            try {
                device.fetchUuidsWithSdp()
            } catch (error: SecurityException) {
                Log.w(TAG, "SDP refresh refused: ${error.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanCallback?.let(scanner::stopDiscovery)
        scanCallback = null
        inquiryReceiver?.let { receiver ->
            runCatching { context.unregisterReceiver(receiver) }
            runCatching { bluetoothAdapter?.cancelDiscovery() }
        }
        inquiryReceiver = null
        sdpReceiver?.let { receiver -> runCatching { context.unregisterReceiver(receiver) } }
        sdpReceiver = null
    }

    /**
     * The GATT services [address] offers. It opens a GATT link, so it holds the radio lease
     * like every other link: a watch the notification forwarder holds hands the radio over
     * for the probe. A radio busy with work that does not yield (a sync) is no answer.
     */
    suspend fun discoverCapabilities(address: String): Set<BleSensorCapability> =
        try {
            radioLeases.withRadioLease(address, RadioLeaseOwner.PROBE) { probeCapabilities(address) }
        } catch (_: RadioLeaseBusyException) {
            emptySet()
        }

    @SuppressLint("MissingPermission")
    private suspend fun probeCapabilities(address: String): Set<BleSensorCapability> =
        withContext(dispatchers.io) {
            suspendCancellableCoroutine { continuation ->
                val adapter = bluetoothAdapter
                if (adapter == null || !adapter.isEnabled) {
                    continuation.resume(emptySet())
                    return@suspendCancellableCoroutine
                }
                val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
                if (device == null) {
                    continuation.resume(emptySet())
                    return@suspendCancellableCoroutine
                }

                val discovered = mutableSetOf<BleSensorCapability>()
                var gatt: BluetoothGatt? = null
                var finished = false
                var timeoutRunnable: Runnable? = null

                fun complete(result: Set<BleSensorCapability>) {
                    if (finished || !continuation.isActive) return
                    finished = true
                    timeoutRunnable?.let { bleHandler.removeCallbacks(it) }
                    runCatching { gatt?.close() }
                    gatt = null
                    continuation.resume(result)
                }

                timeoutRunnable = Runnable { complete(discovered.toSet()) }

                continuation.invokeOnCancellation {
                    finished = true
                    timeoutRunnable?.let { bleHandler.removeCallbacks(it) }
                    runCatching { gatt?.disconnect() }
                    runCatching { gatt?.close() }
                    gatt = null
                }

                gatt = device.connectGatt(
                    context,
                    false,
                    object : BluetoothGattCallback() {
                        @SuppressLint("MissingPermission")
                        override fun onConnectionStateChange(
                            gatt: BluetoothGatt,
                            status: Int,
                            newState: Int,
                        ) {
                            when (newState) {
                                BluetoothProfile.STATE_CONNECTED -> gatt.discoverServices()
                                BluetoothProfile.STATE_DISCONNECTED -> complete(discovered.toSet())
                            }
                        }

                        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                            if (status == BluetoothGatt.GATT_SUCCESS) {
                                gatt.services.forEach { service ->
                                    discovered.addAll(BleUuids.capabilitiesForService(service.uuid))
                                }
                            }
                            runCatching { gatt.disconnect() }
                        }
                    },
                    BluetoothDevice.TRANSPORT_LE,
                    BluetoothDevice.PHY_LE_1M,
                    bleHandler,
                )
                bleHandler.postDelayed(timeoutRunnable!!, CAPABILITY_DISCOVERY_TIMEOUT_MS)
            }
        }

    /**
     * Every bond Android knows the radio of, Classic ones too: earbuds bonded for audio are often
     * Classic only, and a family reads them by the services their bond lists. Listing one offers
     * nothing by itself: a screen shows only what classifies as a watch or what a family claims.
     */
    @SuppressLint("MissingPermission")
    private fun bondedDevices(): List<BluetoothDevice> =
        try {
            bluetoothAdapter?.bondedDevices?.filter {
                it.type == BluetoothDevice.DEVICE_TYPE_LE ||
                    it.type == BluetoothDevice.DEVICE_TYPE_DUAL ||
                    it.type == BluetoothDevice.DEVICE_TYPE_CLASSIC
            }.orEmpty()
        } catch (error: SecurityException) {
            Log.w(TAG, "Bonded devices refused: ${error.message}")
            emptyList()
        }

    @SuppressLint("MissingPermission")
    private fun addScanResult(result: ScanResult) {
        val device = result.device ?: return
        val address = device.address.uppercase()
        val advertisedUuids = result.scanRecord?.serviceUuids?.map { it.uuid }.orEmpty()
        val serviceCapabilities = advertisedUuids
            .flatMap { BleUuids.capabilitiesForService(it) }
            .toSet()
        // Which integration claims this advertisement as a sync watch. The
        // scanner carries no protocol knowledge of its own.
        val advertisedUuidStrings = advertisedUuids.map { it.toString() }
        val advertisesSync =
            scanClassifiers.any { it.advertisesSyncService(advertisedUuidStrings) }
        val wanted = claimedScanServices
        // Atomic per key: the SDP receiver updates the same entry on the main thread.
        val listed = scanResults.compute(address) { _, existing -> BleDiscoveredDevice(
            address = address,
            // The name the system keeps for the device, or the one this advertisement carries: a device never seen has only that.
            name = device.name ?: result.scanRecord?.deviceName ?: existing?.name,
            rssi = result.rssi,
            suggestedCapabilities = (existing?.suggestedCapabilities.orEmpty() + serviceCapabilities).toSet(),
            // Sticky across advertisements: one sighting of the member service settles it.
            advertisesSyncService = advertisesSync || (existing?.advertisesSyncService ?: false),
            // Bond evidence comes from the bonded list and SDP, never an advertisement.
            classicServiceUuids = existing?.classicServiceUuids.orEmpty(),
            // Sticky too: an advertisement may carry some of the services, the next the rest.
            advertisedServiceUuids = existing?.advertisedServiceUuids.orEmpty() +
                advertisedUuids.map { it.toString().lowercase() },
            // The latest of each company: a device says its state here, and the state moves.
            manufacturerData = existing?.manufacturerData.orEmpty() + manufacturerData(result),
        ).takeIf { found ->
            // A scan that hears everything lists what it looks for and what a family claims, as the inquiry does.
            existing != null || wanted == null || advertisedUuids.any { it in wanted } || classifyDiscoveredDevice(found) != DeviceClassification.SENSOR
        } }
        if (listed != null) publishScanResults()
    }

    /** One advertisement's manufacturer data, by company id, as lowercase hex. */
    private fun manufacturerData(result: ScanResult): Map<Int, String> {
        val data = result.scanRecord?.manufacturerSpecificData ?: return emptyMap()
        return buildMap { data.forEach { company, bytes -> bytes?.let { put(company, it.toHexString()) } } }
    }

    /**
     * Maps a discovered device to how it registers: Garmin watch, Edge,
     * WearOS watch, or a plain sensor. Garmin's verdict beats the name match.
     */
    fun classifyDiscoveredDevice(device: BleDiscoveredDevice): DeviceClassification =
        classifyDevice(device, deviceClassifiers)

    private fun publishScanResults() {
        _discoveredDevices.value = scanResults.values.sortedWith(
            compareByDescending<BleDiscoveredDevice> { it.rssi ?: Int.MIN_VALUE }
                .thenBy { it.displayLabel() },
        )
    }


    private fun BleDiscoveredDevice.displayLabel(): String =
        name?.ifBlank { address } ?: address


    companion object {
        private const val TAG = "BleSensorCoordinator"
        private const val CAPABILITY_DISCOVERY_TIMEOUT_MS = 8_000L
    }
}
/** Major classes that never run the OpenWatch Wear OS app. */
private val NeverRunsTheApp = setOf(
    BluetoothClass.Device.Major.AUDIO_VIDEO,
    BluetoothClass.Device.Major.PERIPHERAL,
    BluetoothClass.Device.Major.IMAGING,
)

private fun Array<ParcelUuid>?.toUuidStrings(): Set<String> =
    this?.map { it.uuid.toString().lowercase() }?.toSet().orEmpty()

@Suppress("DEPRECATION")
private inline fun <reified T : Parcelable> Intent.parcelable(key: String): T? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, T::class.java)
    } else {
        getParcelableExtra(key)
    }

@Suppress("DEPRECATION")
private fun Intent.parcelableArray(key: String): Array<out Parcelable>? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableArrayExtra(key, ParcelUuid::class.java)
    } else {
        getParcelableArrayExtra(key)
    }
