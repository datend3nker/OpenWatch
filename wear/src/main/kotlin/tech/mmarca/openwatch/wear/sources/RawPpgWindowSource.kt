package tech.mmarca.openwatch.wear.sources

import android.os.Handler

/** A window of the watch's raw photoplethysmogram: [timesMillis] on the sensor's clock and the [values] at them. */
internal class RawPpgWindow(val timesMillis: DoubleArray, val values: DoubleArray)

/**
 * The raw PPG of a window, for the pulse-wave log ([PulseWaveRecorder]): whoever serves it hands the
 * samples back as they came, and the recorder finds the features. One window at a time; a source
 * holds its window's samples, so the log has an instance of its own.
 */
internal interface RawPpgWindowSource {
    /** Whether the watch has the raw PPG. */
    val isAvailable: Boolean

    /** Starts collecting at [startMillis], on [handler]'s thread; false when the registration failed. */
    fun begin(handler: Handler, startMillis: Long): Boolean

    /** Ends the window and hands back what it collected; on [begin]'s thread. Null when none is running. */
    fun takeWindow(): RawPpgWindow?

    /** Drops a window that is running. */
    fun cancel()
}
