package tech.mmarca.openwatch.devices.huawei

import tech.mmarca.openwatch.devices.core.DeviceClassification
import tech.mmarca.openwatch.devices.core.DeviceClassifier
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration

/** The family's names. Its id and its record ids are stored (the registry, Health Connect): do not rename them. */
object HuaweiWatches {

    /** The family's persisted name: its devices' `integration`, its key in the `DeviceFamily` map. */
    const val FAMILY_ID = "HUAWEI"

    val INTEGRATION = DeviceIntegration(FAMILY_ID)

    /** The serial channel a band offers over Bluetooth Classic, as its service record names it. */
    const val SERIAL_SERVICE = "82ff3820-8411-400c-b85a-55bdb32cf060"

    /** The longest Huawei ID a pairing takes; the vendor's are 17 digits. */
    const val ACCOUNT_MAX_LENGTH = 20

    /** The band's GATT service, which it advertises over BLE, and its two characteristics. */
    const val GATT_SERVICE = "0000fe86-0000-1000-8000-00805f9b34fb"
    const val GATT_WRITE = "0000fe01-0000-1000-8000-00805f9b34fb"
    const val GATT_NOTIFY = "0000fe02-0000-1000-8000-00805f9b34fb"

    /**
     * The names the bands and watches of the plain Huawei protocol advertise, each followed by
     * the end of its address. Not the Honor Band 7, 9 and 10, which
     * pair another way; not the Band A2, which talks unsealed; not the watches that only speak
     * Bluetooth Classic ([CLASSIC_NAME_PREFIXES], or a bond's serial channel). A HUAWEI Band 11
     * is the one checked on a real band.
     */
    val NAME_PREFIXES: List<String> = listOf(
        "huawei band 2-", "huawei band 2 pro-",
        "huawei band 3-", "huawei band 3 pro-", "huawei band 3e-",
        "huawei band 4-", "huawei band 4 pro-", "huawei band 4e-",
        "huawei band 6-", "huawei band 7-", "huawei band 8-", "huawei band 9-", "huawei band 10-",
        "huawei band 11-", "huawei band 11 pro-",
        "huawei watch fit-", "huawei watch gt-", "huawei watch gt 2e-",
        "honor band 3-", "honor band 4-", "honor band 5-", "honor band 6-", "honor watch-",
    )

    /**
     * The names of the watches with a cuff, which speak the same protocol over Bluetooth Classic
     * alone. Claimed by name only where the Classic inquiry found them: a WATCH D3 has a second
     * address on BLE, under the same name, that takes no pairing.
     */
    val CLASSIC_NAME_PREFIXES: List<String> = listOf("huawei watch d2-", "huawei watch d3-")

    /** Whether [name] is one a band of the family advertises. */
    fun isBandName(name: String?): Boolean = startsWithAny(name, NAME_PREFIXES)

    /** Whether [name] is one a Classic-only watch of the family answers an inquiry with. */
    fun isClassicWatchName(name: String?): Boolean = startsWithAny(name, CLASSIC_NAME_PREFIXES)

    private fun startsWithAny(name: String?, prefixes: List<String>): Boolean {
        val lower = name?.trim()?.lowercase() ?: return false
        return prefixes.any { lower.startsWith(it) }
    }
}

/**
 * Claims a device for the family by its name, by the serial channel its bond lists, or by the
 * GATT service it advertises. Registered as a watch, which is how OpenVitals shows a wrist
 * device of OpenWatch, band or not.
 */
class HuaweiDeviceClassifier : DeviceClassifier {

    override fun classify(device: BleDiscoveredDevice): DeviceClassification? =
        if (
            HuaweiWatches.isBandName(device.name) ||
            (device.foundOverClassic && HuaweiWatches.isClassicWatchName(device.name)) ||
            HuaweiWatches.SERIAL_SERVICE in device.classicServiceUuids ||
            HuaweiWatches.GATT_SERVICE in device.advertisedServiceUuids
        ) {
            DeviceClassification(integration = HuaweiWatches.INTEGRATION, kind = BleDeviceKind.WATCH)
        } else {
            null
        }
}
