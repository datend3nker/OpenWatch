package tech.mmarca.openwatch.wear.sources

import android.os.Handler
import tech.mmarca.openwatch.wearlink.HeartRateInterval

/**
 * Where the heart rate comes from: the Android sensor ([SensorHeartRateSource])
 * or the Samsung Health Platform (`vendor/samsung/SamsungHeartRateSource`), chosen in
 * [WearGraph]. [HeartRateRecorder] owns the thread, the store, the choice
 * between the two and the fall-back; a source only measures between [start]
 * and [stop], and calls its [Sink] on the handler it was started with.
 */
internal interface HeartRateSource {

    /** Whether this watch can serve the source at all. */
    val isAvailable: Boolean

    /**
     * Starts measuring at [interval]; [live] asks for every reading as it happens, unbatched
     * (a workout's), which only the sensor does: the Samsung platform sets its own pace and
     * ignores it. False when the source refused (no sensor, a refused registration or bind).
     */
    fun start(interval: HeartRateInterval, handler: Handler, sink: Sink, live: Boolean): Boolean

    /** Stops measuring; safe to call when not started. */
    fun stop()

    /**
     * Asks for the readings the source still holds back, now. Only a source that batches acts on
     * it: a held batch is handed over as readings, the same way a due one is. Any thread.
     */
    fun flush() = Unit

    /** The power-save alarm fired. Only a source that schedules its own windows acts on it. Any thread. */
    fun onAlarm() = Unit

    /** What a source hands the recorder. */
    interface Sink {
        /** A usable reading: in contact, reliable, a rate a heart has. */
        fun onReading(epochMillis: Long, bpm: Int)

        /** No contact with the wrist, or a reading the source marked unusable. */
        fun onNoContact(epochMillis: Long)

        /** The source failed or stayed silent, for [why]; the recorder falls back to the sensor. */
        fun onFailed(why: String)

        /**
         * A batch arrived: the processor is awake, so every other sensor's buffer can be emptied in the
         * same wake-up ([SensorWakeSync]). Once per batch; while live, no more often than a batch would come.
         */
        fun onBatch()
    }
}
