package tech.mmarca.openwatch.devices.wearos

import tech.mmarca.openwatch.data.repository.contract.WearOsRunDynamicsRepository
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.wearlink.WearLinkSince

/**
 * Keeps a watch's run dynamics ([WearOsSeries.RUN_DYNAMICS], `SINCE rd`) in the phone's database,
 * page by page by the watch's cursor, which moves after each page is stored. The first pull asks
 * for everything the watch keeps (a month). A watch that records none answers with nothing, and
 * costs no request. No Health Connect grant is involved, so nothing is held back.
 */
internal class WearOsRunDynamicsSync(
    private val repository: WearOsRunDynamicsRepository,
    private val cursors: WearOsSyncCursorStore,
) {

    /** The minutes stored; null when no bonded watch matches. */
    suspend fun sync(device: BleSensorDevice, reader: WearOsSeriesReader, onPage: () -> Unit = {}): Int? {
        val series = WearOsSeries.RUN_DYNAMICS
        val start = cursors.seriesCursor(device.id, series.key) ?: WearLinkSince.afterTime(0)
        var stored = 0
        val found = reader.pages(device, series, start) { page ->
            onPage()
            if (page.values.isNotEmpty()) {
                repository.store(device.id, page.values)
                stored += page.values.size
            }
            cursors.setSeriesCursor(device.id, series.key, page.cursor)
            true
        }
        WearOsLog.log("run dynamics: $stored minute(s) stored")
        return stored.takeIf { found }
    }
}
