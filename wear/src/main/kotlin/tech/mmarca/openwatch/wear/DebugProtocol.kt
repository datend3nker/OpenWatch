package tech.mmarca.openwatch.wear

import android.content.Context
import android.content.pm.ApplicationInfo
import android.hardware.Sensor
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject

/**
 * The debug build's measurement log: what the watch did and what it cost, so
 * a worn night answers the open power and source questions without adb
 * attached. Debuggable builds only; a release build never writes it.
 *
 * Two kinds of line, one JSON object each, in `files/debug/protocol-<day>.jsonl`:
 * - an event (`"k":"ev"`): a recorder changed its plan, a heart rate window
 *   opened or closed, a Samsung platform delivery arrived, an HRV window ended;
 * - a snapshot (`"k":"snap"`): the battery, the power state and the plan in
 *   force, plus every counter since the last snapshot, then the counters
 *   reset. [DebugSnapshots] writes one at each battery percent and at each
 *   screen, idle, charger or plan change, so the log never wakes the watch
 *   itself.
 *
 * The file stays in the app's private storage; `scripts/wear-debug-report.py`
 * pulls it with `run-as`. Seven days are kept.
 *
 * One per process, held by [WearGraph]; [off] is one that records nothing.
 */
class DebugProtocol private constructor(private val dir: File?) {

    /** True in a debuggable build; every call is a no-op otherwise. */
    val isEnabled: Boolean = dir != null

    private val writer by lazy { Executors.newSingleThreadExecutor { Thread(it, "DebugProtocol") } }
    private val counters = ConcurrentHashMap<String, AtomicLong>()
    private val lastArrival = ConcurrentHashMap<String, Long>()
    private val day = SimpleDateFormat("yyyyMMdd", Locale.US)

    /**
     * A logcat line that carries a value (a reading, a time, a sensor's
     * name), in a debuggable build only; elsewhere [message] is never even
     * built. A line like that never goes to `Log.i` or `Log.d` directly: R8
     * strips those from a release (`proguard-rules.pro`), but a build that
     * skipped R8, as a non-debuggable debug build does, would keep them, and
     * text that leaves the app holds structure, not data. Warnings and errors
     * stay on `Log`, with the throwable and no value.
     */
    inline fun log(tag: String, message: () -> String) {
        if (isEnabled) Log.d(tag, message())
    }

    /** Adds [n] to the counter [key]; the next snapshot reports and resets it. */
    fun count(key: String, n: Long = 1) {
        if (!isEnabled) return
        counters.getOrPut(key) { AtomicLong() }.addAndGet(n)
    }

    /**
     * One sensor event for [key]: counts it under `<key>.events`, and under
     * `<key>.batches` when it is the first after a pause, which is one
     * delivery and, for a batched sensor, one wake-up of the processor.
     */
    fun arrival(key: String) {
        if (!isEnabled) return
        count("$key.events")
        val now = android.os.SystemClock.elapsedRealtime()
        val last = lastArrival.put(key, now)
        if (last == null || now - last > BATCH_GAP_MILLIS) count("$key.batches")
    }

    /** Keeps the largest value of [key] since the last snapshot. */
    fun max(key: String, value: Long) {
        if (!isEnabled) return
        val counter = counters.getOrPut(key) { AtomicLong(Long.MIN_VALUE) }
        while (true) {
            val current = counter.get()
            if (value <= current || counter.compareAndSet(current, value)) return
        }
    }

    /**
     * A recorder registered [sensor]: the variant it took (wake-up or not),
     * the sampling period and report latency it asked for, and the sensor's
     * FIFO, so a report tells whether a batch fits on this watch
     * ([SensorReport]). [sampling] is microseconds or a `SENSOR_DELAY_*`
     * constant; [latencyMicros] is 0 for an unbatched registration.
     */
    fun registered(recorder: String, sensor: Sensor, sampling: Int, latencyMicros: Int) {
        if (!isEnabled) return
        event(
            "Sensors", "registered",
            "recorder" to recorder,
            "type" to sensor.stringType,
            "name" to sensor.name,
            "wakeUp" to sensor.isWakeUpSensor,
            "samplingUs" to SensorReport.samplingMicros(sampling),
            "latencyUs" to latencyMicros,
            "fifoReserved" to sensor.fifoReservedEventCount,
            "fifoMax" to sensor.fifoMaxEventCount,
            "mode" to sensor.reportingMode,
        )
    }

    fun event(source: String, name: String, vararg fields: Pair<String, Any?>) {
        if (!isEnabled) return
        val line = JSONObject().put("t", System.currentTimeMillis()).put("k", "ev").put("src", source).put("ev", name)
        for ((key, value) in fields) line.put(key, value ?: JSONObject.NULL)
        append(line)
    }

    /** A snapshot line from [fields] and the counters, which then start again from zero. */
    fun snapshot(reason: String, fields: Map<String, Any?>) {
        if (!isEnabled) return
        val line = JSONObject().put("t", System.currentTimeMillis()).put("k", "snap").put("why", reason)
        for ((key, value) in fields) line.put(key, value ?: JSONObject.NULL)
        val drained = JSONObject()
        for ((key, counter) in counters) {
            val value = counter.getAndSet(if (key.endsWith(".max")) Long.MIN_VALUE else 0L)
            if (value != 0L && value != Long.MIN_VALUE) drained.put(key, value)
        }
        line.put("c", drained)
        append(line)
    }

    /**
     * A completed raw PPG window as `files/debug/ppg-<epoch>.csv`, the last [PpgDump.KEEP] kept ([PpgDump]); the
     * `window` is the sensor's own samples and goes nowhere but the watch's private storage and adb. [outcome] names what
     * became of the window. Debuggable builds only.
     */
    fun dumpPpgWindow(epochMillis: Long, times: DoubleArray, values: DoubleArray, motionLevel: Double?, outcome: String) {
        val target = dir ?: return
        val t = times.copyOf()
        val v = values.copyOf()
        writer.execute {
            try {
                PpgDump.write(target, epochMillis, t, v, motionLevel, outcome)
            } catch (e: java.io.IOException) {
                Log.w(TAG, "PPG window dump failed", e)
            }
        }
    }

    private fun append(line: JSONObject) {
        val target = dir ?: return
        writer.execute {
            try {
                File(target, "protocol-${day.format(Date())}.jsonl").appendText(line.toString() + "\n")
            } catch (e: java.io.IOException) {
                Log.w(TAG, "Protocol write failed", e)
            }
        }
    }

    private fun pruneOldFiles() {
        val files = dir?.listFiles { file -> file.name.startsWith("protocol-") }?.sortedBy { it.name } ?: return
        files.dropLast(KEEP_DAYS).forEach { it.delete() }
    }

    companion object {
        private const val TAG = "DebugProtocol"
        private const val KEEP_DAYS = 7

        /** Events closer than this belong to one delivery. */
        private const val BATCH_GAP_MILLIS = 2_000L

        /** The app's protocol: on in a debuggable build, [off] in any other. */
        fun of(context: Context): DebugProtocol {
            if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
                // A raw window left by a debug build is removed, as the phone's bp-pairs.csv is.
                PpgDump.removeAll(File(context.filesDir, "debug"))
                return off()
            }
            return DebugProtocol(File(context.filesDir, "debug").apply { mkdirs() }).apply { writer.execute { pruneOldFiles() } }
        }

        /** A protocol that records nothing, for a release build and for tests. */
        fun off(): DebugProtocol = DebugProtocol(null)
    }
}
