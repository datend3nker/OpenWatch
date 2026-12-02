package tech.mmarca.openwatch.wear.workout

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.SensorTime

/**
 * The raw accelerometer and gyroscope of one workout at 50 Hz, in a file of its own: a run's dynamics are worked
 * out from it once the run ends ([RunDynamicsJob]), which deletes it, unless the `record_motion` setting keeps it
 * for study. One gzip CSV a workout in `files/motion/`, `epochMillis,sensor,x,y,z` with `a` for the accelerometer
 * (m/s²) and `g` for the gyroscope (rad/s); the newest [KEEP] files stay. It never leaves the watch by itself: a
 * kept one is read with adb (`run-as`). Runs on the handler it is started with.
 */
internal class MotionLog(private val context: Context, private val debug: DebugProtocol) : SensorEventListener {

    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var out: GZIPOutputStream? = null

    /** The file being written, or written once [stop] closed it; null before [start] or when it could not be opened. */
    var file: File? = null
        private set
    private var rows = 0L

    /** Starts writing `motion-[startMillis].csv.gz`; false when there is no file or no sensor to read. */
    fun start(handler: Handler, startMillis: Long): Boolean {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        prune(dir)
        val target = File(dir, "motion-$startMillis.csv.gz")
        val stream = try {
            GZIPOutputStream(target.outputStream().buffered())
        } catch (e: IOException) {
            debug.event("Motion", "openFailed", "error" to e.javaClass.simpleName)
            return false
        }
        out = stream
        file = target
        stream.write("epochMillis,sensor,x,y,z\n".toByteArray())
        var any = false
        for (type in listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE)) {
            val sensor = sensors.getDefaultSensor(type) ?: continue
            if (sensors.registerListener(this, sensor, PERIOD_MICROS, 0, handler)) {
                debug.registered("motionLog", sensor, PERIOD_MICROS, 0)
                any = true
            }
        }
        if (!any) stop()
        return any
    }

    fun stop() {
        sensors.unregisterListener(this)
        val stream = out ?: return
        out = null
        try {
            stream.close()
        } catch (e: IOException) {
            debug.event("Motion", "closeFailed", "error" to e.javaClass.simpleName)
        }
        debug.event("Motion", "closed", "rows" to rows)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val stream = out ?: return
        if (event.values.size < AXES) return
        val at = SensorTime.epochMillisOf(event.timestamp)
        val tag = if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) 'a' else 'g'
        try {
            stream.write("$at,$tag,${event.values[0]},${event.values[1]},${event.values[2]}\n".toByteArray())
            rows++
        } catch (e: IOException) {
            debug.event("Motion", "writeFailed", "error" to e.javaClass.simpleName)
            stop()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun prune(dir: File) {
        dir.listFiles { file -> file.name.startsWith("motion-") }?.sortedByDescending { it.name }?.drop(KEEP - 1)?.forEach { it.delete() }
    }

    private companion object {
        const val DIR = "motion"
        const val AXES = 3
        const val PERIOD_MICROS = 20_000
        const val KEEP = 10
    }
}
