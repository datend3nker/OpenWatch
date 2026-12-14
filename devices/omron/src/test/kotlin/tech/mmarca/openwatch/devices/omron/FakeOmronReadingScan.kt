package tech.mmarca.openwatch.devices.omron

import tech.mmarca.openwatch.devices.core.ManufacturerDataFilter
import tech.mmarca.openwatch.devices.core.ble.BleScanState

/** A scan that keeps what it was asked to listen for, and answers as the phone's chip would. */
class FakeOmronReadingScan : OmronReadingScan {

    var filters: List<ManufacturerDataFilter> = emptyList()

    /** How many times a scan was started: the system refuses an app that starts many a minute. */
    var starts = 0

    var keptUp = false

    override fun listen(filters: List<ManufacturerDataFilter>): BleScanState? {
        this.filters = filters
        if (filters.isEmpty()) return null
        starts++
        return BleScanState.RUNNING
    }

    override fun keepUp(on: Boolean) {
        keptUp = on
    }

    /** Whether the system would deliver [advertisement], sent from [address]. */
    fun passes(address: String, advertisement: String): Boolean =
        filters.any { it.matches(address, advertisement.hexToByteArray()) }
}
