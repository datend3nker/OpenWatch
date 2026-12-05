package tech.mmarca.openwatch.wear.sources

import android.os.Handler

/**
 * The wrist's movement from a vendor's own collector instead of the Android accelerometer: the
 * sleep minutes' readings, gathered without waking the processor and handed over in batches
 * (`vendor/samsung/SamsungMotionSource`). A recorder takes one through `VendorSources.motion`
 * and falls back to the accelerometer when it refuses or fails.
 */
internal interface MotionSource {

    /** Starts delivering to [sink] on [handler]'s thread. False when refused at once. */
    fun start(handler: Handler, sink: Sink): Boolean

    fun stop()

    interface Sink {
        /** One reading in g, at the accelerometer's 6.25 Hz the minute features are tuned at. */
        fun onAcceleration(epochMillis: Long, xG: Double, yG: Double, zG: Double)

        /** A batch was handed over: the processor is awake for it, and its readings are all in. */
        fun onBatch()

        /** The source failed or went away, for [why]; the recorder falls back to the accelerometer. */
        fun onFailed(why: String)
    }
}
