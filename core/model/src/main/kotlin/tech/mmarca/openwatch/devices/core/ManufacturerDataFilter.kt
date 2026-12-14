package tech.mmarca.openwatch.devices.core

/**
 * A scan filter on one device's manufacturer data, free of the framework: the bytes to find
 * after the company id, under the bits that matter, in what [address] alone advertises. The
 * radio applies the same test in hardware.
 */
class ManufacturerDataFilter(val address: String, val data: ByteArray, val mask: ByteArray) {

    /** Whether [manufacturerData], heard from [from], would pass this filter. */
    fun matches(from: String, manufacturerData: ByteArray): Boolean =
        from.equals(address, ignoreCase = true) &&
            manufacturerData.size >= data.size &&
            data.indices.all { (manufacturerData[it].toInt() and mask[it].toInt()) == (data[it].toInt() and mask[it].toInt()) }
}
