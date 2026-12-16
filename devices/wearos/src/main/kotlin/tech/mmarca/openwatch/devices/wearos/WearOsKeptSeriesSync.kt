package tech.mmarca.openwatch.devices.wearos

import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.wearlink.WearLinkSince

/**
 * Keeps a series no Health Connect type holds in the phone's database, a run's dynamics
 * ([WearOsSeries.RUN_DYNAMICS]) or an ECG's trace and recording ([WearOsSeries.ECG_TRACE],
 * [WearOsSeries.ECG]): page by page by the watch's cursor, which moves after each page is stored.
 * The first pull asks for everything the watch keeps (a month). A watch that records none answers
 * with nothing; one that does not announce the series (no ECG on it) costs no request. No Health
 * Connect grant is involved, so nothing is held back.
 */
internal class WearOsKeptSeriesSync<T : Any>(
    private val series: WearSeries<T>,
    private val cursors: WearOsSyncCursorStore,
    private val store: suspend (deviceId: String, values: List<T>) -> Unit,
) {

    /** The values stored; null when no bonded watch matches. */
    suspend fun sync(device: BleSensorDevice, reader: WearOsSeriesReader, onPage: () -> Unit = {}): Int? {
        val start = cursors.seriesCursor(device.id, series.key) ?: WearLinkSince.afterTime(0)
        var stored = 0
        val found = reader.pages(device, series, start) { page ->
            onPage()
            if (page.values.isNotEmpty()) {
                store(device.id, page.values)
                stored += page.values.size
            }
            cursors.setSeriesCursor(device.id, series.key, page.cursor)
            true
        }
        WearOsLog.log("${series.key}: $stored value(s) stored")
        return stored.takeIf { found }
    }
}
