package tech.mmarca.openwatch.devices.garmin.wellness

import tech.mmarca.healthcalculations.insights.AscentCredit

/**
 * Walks the watch's running total of the height climbed today, in millimetres, across one
 * local day. The total restarts at the watch's midnight, where the file that ends says the
 * old total and the one that begins says zero, at the same instant and in no certain order.
 *
 * @param total where the counter last stood. Null when nothing is known of it.
 * @param adoptSilently whether a first reading only sets where the counter stands. A watermark
 *   from before floors were read says nothing of the climb already behind the reading, which can
 *   still be yesterday's just past midnight.
 */
internal class FitAscentWalk(total: Int?, private val adoptSilently: Boolean) {
    var total: Int? = total
        private set

    /** What was climbed since the instant before, given every reading of this one. */
    fun climbedAt(readings: List<Int>?): Int {
        if (readings.isNullOrEmpty()) return 0
        val low = readings.min()
        val high = readings.max()
        val before = total
        if (before == null) {
            // The lowest: beside a restart, the higher one is the day before's.
            total = low
            return if (adoptSilently) 0 else low
        }
        if (low >= before) {
            total = high
            return high - before
        }
        // The counter restarted, so what it says now was climbed since.
        if (high < before) {
            total = high
            return high
        }
        total = low
        return (high - before) + low
    }
}

/**
 * [millimetres] climbed as floors, a fraction kept so a day's partial floors add up. Every metre
 * counts, unlike a Wear OS watch's raw barometer ([AscentCredit.creditedMetres]): the watch has
 * already left out what it does not take for climbing.
 */
internal fun fitFloorsOf(millimetres: Int): Double =
    millimetres / MillimetresPerMetre / AscentCredit.METRES_PER_FLOOR

private const val MillimetresPerMetre = 1000.0
