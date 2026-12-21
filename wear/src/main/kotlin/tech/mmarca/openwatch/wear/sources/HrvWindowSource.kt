package tech.mmarca.openwatch.wear.sources

import android.os.Handler
import tech.mmarca.healthcalculations.signal.HrvWindowResult

/**
 * What one night window gave: its RMSSD and its breathing rate, either may
 * be missing. [breathingRoutes] counts the routes the rate rests on: two for
 * the raw PPG when its beat intervals and signal baseline agree, one when only
 * one of them had a clear peak, and one for a source that reports only intervals.
 */
internal class NightWindowResult(
    val hrv: HrvWindowResult?,
    val breathsPerMinute: Double? = null,
    val breathingRoutes: Int = 0,
) {
    val isEmpty: Boolean get() = hrv == null && breathsPerMinute == null
}

/**
 * Where the beats of one HRV window come from: Samsung's raw PPG
 * ([PpgWindowSource]), the Samsung platform's own intervals
 * (`vendor/samsung/SamsungIbiSource`) or, for a spot HRV, the single beats of a
 * heart-beat sensor ([HeartBeatWindowSource]), all built in [WearGraph]. The
 * night's windows ([NightHrvRecorder]) and a spot HRV ([SpotMeasurements])
 * each have instances of their own, since a source holds one window at a
 * time. Its user owns the schedule, the wake lock and what is kept; a source
 * only listens between [begin] and [finish]. Every call is on the user's
 * handler thread, and so is every [finish] callback.
 */
internal interface HrvWindowSource {
    /** Whether this watch can serve the source at all. */
    val isAvailable: Boolean

    /** Whether the last window ended with the source not serving (an error, or nothing at all): a reason to fall back. */
    val lastWindowFailed: Boolean
        get() = false

    /** Starts listening for the window that opens at [startMillis]. False when the source refused. */
    fun begin(handler: Handler, startMillis: Long): Boolean

    /**
     * [begin] for a window whose RMSSD rests on at least [minCleanBeats] clean beats, fewer than the source's
     * own floor: a short daytime window. A source that does not compute the RMSSD itself ignores it.
     */
    fun begin(handler: Handler, startMillis: Long, minCleanBeats: Int): Boolean = begin(handler, startMillis)

    /** Stops listening and hands over the window's result, null for none, possibly after a short wait. */
    fun finish(endMillis: Long, onResult: (NightWindowResult) -> Unit)

    /** Stops listening and drops the window. */
    fun cancel()
}
