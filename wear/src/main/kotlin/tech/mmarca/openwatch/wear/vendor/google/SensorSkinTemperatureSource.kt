package tech.mmarca.openwatch.wear.vendor.google

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.SensorTime
import tech.mmarca.openwatch.wear.sources.SkinReading
import tech.mmarca.openwatch.wear.sources.SourceFailure
import tech.mmarca.openwatch.wear.sources.SpotSource

/**
 * Skin temperature on the Pixel Watch: the raw vendor sensor
 * `com.google.sensor.skin_temperature`, found through the sensor list by its
 * string type (the way the PPG spike in [PpgRawLogger] opens Samsung's — the
 * SDK has no `getDefaultSensor(String)` overload) behind the
 * `health.READ_SKIN_TEMPERATURE` grant the manifest already declares. Every
 * other watch — every Samsung one, where that sensor is signature-gated — has
 * no such sensor, reports itself unavailable through [isAvailable], and
 * [WearGraph] keeps the Samsung platform's tracker.
 *
 * The sensor delivers on-change, in 0.2 °C steps: every 30 s or so while the
 * temperature moves, and on a steady night silent for up to 50 min while worn
 * (Pixel Watch 5, 2026-11-28). So its silence means the value stands, and
 * [SkinTemperatureRecorder] repeats the last one for up to [HOLD_LAST_MILLIS].
 * It carries a single channel: skin, no ambient, so [SkinReading.ambientCelsius]
 * is NaN for every point. [SkinTemperatureRecorder] knows the channel is
 * absent and stamps a placeholder ambient only for the wire. Non-wake-up and
 * unbatched: recording all day, it must not wake the processor; its points
 * wait in the FIFO for the next wake-up and keep their own times.
 */
internal class SensorSkinTemperatureSource(
    private val context: Context,
    private val debug: DebugProtocol,
) : SpotSource<SkinReading>, SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    /** Set by [start], cleared by [stop]. */
    private var sink: SpotSource.Sink<SkinReading>? = null

    /** When [start] registered the listener. */
    private var registeredAtMillis = 0L

    override val isAvailable: Boolean
        get() = skinSensor() != null

    override fun start(handler: Handler, sink: SpotSource.Sink<SkinReading>): Boolean {
        val found = skinSensor() ?: return false
        this.sink = sink
        registeredAtMillis = System.currentTimeMillis()
        val registered = try {
            sensorManager.registerListener(this, found, SAMPLING, 0, handler)
                .also { if (it) debug.registered("skinTemperature", found, SAMPLING, 0) }
        } catch (e: SecurityException) {
            // The grant was revoked between the availability check and here.
            debug.event("Skin", "source_refused", "error" to e)
            false
        }
        if (!registered) {
            this.sink = null
            sink.onError(SourceFailure.OTHER)
        }
        return registered
    }

    override fun stop() {
        sensorManager.unregisterListener(this)
        sink = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        // By string type, not the numeric constant: the vendor sensor is not
        // the `android.sensor.skin_temperature` the AOSP constant names.
        if (event.sensor.stringType != SKIN_SENSOR_TYPE) return
        val target = sink ?: return
        val at = SensorTime.epochMillisOf(event.timestamp)
        // The reading handed to a new listener is the sensor's standing value, stamped when it last
        // changed; a point that waited in the FIFO for a wake-up was taken after registering.
        val pointAt = pointTime(at, registeredAtMillis) ?: return
        // NaN ambient, not a placeholder: the recorder owns the missing-ambient policy.
        target.onReadings(listOf(SkinReading(pointAt, event.values[0], Float.NaN, isMeasuredSkinPoint(event.accuracy))))
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /**
     * The non-wake-up variant where there is one: recording all day, it must not wake the
     * processor every ~30 s; its points wait in the FIFO for the next wake-up (the heart
     * rate's batches come about every 25 s on Pixel).
     */
    private fun skinSensor(): Sensor? = sensorManager.getSensorList(Sensor.TYPE_ALL)
        .filter { it.stringType == SKIN_SENSOR_TYPE }
        .let { found -> found.firstOrNull { !it.isWakeUpSensor } ?: found.firstOrNull() }

    companion object {
        private const val SKIN_SENSOR_TYPE = "com.google.sensor.skin_temperature"

        /** How long a silence still means "unchanged": past the 50 min seen worn, short of a lost sensor. */
        const val HOLD_LAST_MILLIS = 90 * 60_000L

        /** The sensor is on-change anyway; the delay asks for no more than its own ~30 s cadence. */
        private const val SAMPLING = SensorManager.SENSOR_DELAY_NORMAL

        /** A reading older than this before registering is the sensor's standing one; younger is as good as current. */
        private const val CACHED_MARGIN_MILLIS = 30_000L

        /**
         * The time a point taken at [eventAtMillis] counts from, for a listener registered at
         * [registeredAtMillis]; null to drop it. The standing value handed at registration
         * counts from the registration, as an on-change sensor's value holds until it changes,
         * unless it is older than a silence may last ([HOLD_LAST_MILLIS]). Every other point
         * keeps its own time, however late it was delivered.
         */
        internal fun pointTime(eventAtMillis: Long, registeredAtMillis: Long): Long? = when {
            eventAtMillis >= registeredAtMillis - CACHED_MARGIN_MILLIS -> eventAtMillis
            eventAtMillis >= registeredAtMillis - HOLD_LAST_MILLIS -> registeredAtMillis
            else -> null
        }

        /**
         * A point the sensor itself stands behind: the Pixel Watch reports
         * medium accuracy or higher while worn. The narrow pure seam the unit
         * tests hold — the accuracy threshold is the sensor contract's only
         * branch, everything else needs a real watch.
         */
        internal fun isMeasuredSkinPoint(accuracy: Int): Boolean =
            accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
    }
}
