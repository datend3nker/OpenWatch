package tech.mmarca.openwatch.wear.vendor.samsung

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.sources.DebugCapture
import tech.mmarca.openwatch.wear.sources.SourceFailure

/**
 * A probe, debuggable builds only, on a spike branch: subscribes to the platform's
 * `ACCELEROMETER_CONTINUOUS` tracker and writes every point as it came (its time,
 * its ints and floats) to a CSV under `files/accel_probe`, with one debug event per
 * delivery (points, span, lag), to learn the point's layout, its rate, and how the
 * platform batches with the screen off.
 */
internal class SamsungAccelProbe(
    private val context: Context,
    private val feed: SamsungHeartRateFeed,
    private val debug: DebugProtocol,
) : DebugCapture, SamsungHeartRateFeed.RawSubscriber {

    private var thread: HandlerThread? = null
    private var writer: BufferedWriter? = null
    private var deliveries = 0L
    private var points = 0L
    private var lastDeliveryAt = 0L
    private var maxGapMs = 0L

    override val isAvailable: Boolean
        get() = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0 && feed.isAvailable

    override val isRunning: Boolean
        get() = thread != null

    override fun start(): Boolean {
        if (thread != null) return true
        if (!isAvailable) return false
        val dir = File(context.filesDir, "accel_probe").apply { mkdirs() }
        val target = File(dir, "accel_${SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())}.csv")
        val out = try {
            BufferedWriter(FileWriter(target), 1 shl 16)
        } catch (e: Exception) {
            Log.e(TAG, "Cannot open the probe file", e)
            return false
        }
        out.write("deliveredAt,epochMillis,ints,floats")
        out.newLine()
        val worker = HandlerThread("SamsungAccelProbe").apply { start() }
        writer = out
        thread = worker
        deliveries = 0
        points = 0
        lastDeliveryAt = 0
        maxGapMs = 0
        if (!feed.subscribeRaw(TRACKER, this, Handler(worker.looper))) {
            debug.event("AccelProbe", "refused")
            stop()
            return false
        }
        debug.event("AccelProbe", "started")
        return true
    }

    override fun stop() {
        val worker = thread ?: return
        feed.unsubscribeRaw(TRACKER, this)
        val out = writer
        Handler(worker.looper).post {
            runCatching { out?.flush(); out?.close() }
            worker.quitSafely()
        }
        writer = null
        thread = null
        debug.event("AccelProbe", "stopped", "deliveries" to deliveries, "points" to points)
    }

    override fun onRawPoints(points: List<RawPoint>) {
        val out = writer ?: return
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        deliveries++
        this.points += points.size
        if (lastDeliveryAt != 0L) maxGapMs = maxOf(maxGapMs, elapsed - lastDeliveryAt)
        lastDeliveryAt = elapsed
        // The first minute is kept whole, to read the layout; after that one summary line per 25 deliveries
        // (about 5 minutes), so a night's probe writes little and wakes no longer than a delivery takes.
        if (deliveries <= 5) {
            try {
                for (point in points) {
                    out.write("$now,${point.epochMillis},${point.ints.joinToString(" ")},${point.floats.joinToString(" ")}")
                    out.newLine()
                }
                out.flush()
            } catch (e: Exception) {
                Log.e(TAG, "Write failed", e)
            }
        }
        if (deliveries % 25 == 0L) {
            debug.event(
                "AccelProbe", "summary",
                "deliveries" to deliveries, "points" to this.points, "maxGapMs" to maxGapMs,
                "lagMs" to now - points.last().epochMillis,
            )
            maxGapMs = 0
        }
    }

    override fun onFlushed() {
        debug.event("AccelProbe", "flushed")
    }

    override fun onError(failure: SourceFailure) {
        debug.event("AccelProbe", "error", "failure" to failure.name)
    }

    override fun onInterrupted() {
        debug.event("AccelProbe", "interrupted")
    }

    private companion object {
        const val TAG = "SamsungAccelProbe"
        /** The SDK's `ACCELEROMETER_CONTINUOUS` is `ACCELEROMETER` on the wire, as `HEART_RATE_CONTINUOUS` is `HEART_RATE`; the platform refuses the SDK name. */
        const val TRACKER = "ACCELEROMETER"
    }
}
