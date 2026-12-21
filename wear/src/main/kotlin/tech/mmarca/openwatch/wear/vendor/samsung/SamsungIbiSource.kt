package tech.mmarca.openwatch.wear.vendor.samsung

import android.os.Handler
import android.os.SystemClock
import tech.mmarca.healthcalculations.signal.HrvRmssd
import tech.mmarca.healthcalculations.signal.IbiPoint
import tech.mmarca.healthcalculations.signal.RespiratoryRate
import tech.mmarca.healthcalculations.signal.SamsungIbiWindow
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.sources.HrvWindowSource
import tech.mmarca.openwatch.wear.sources.NightWindowResult

/**
 * The beat-to-beat intervals the Samsung Health Platform computes itself,
 * for a night-time HRV window, read from the shared [SamsungHeartRateFeed].
 * The source subscribes only for the window (the feed may already run for
 * the heart rate recorder). With the screen off the platform hands its
 * points over in batches up to ten minutes late, and a flush does not hurry
 * them (on a Galaxy Watch7 the flush answered in 0.2 s and the window's own
 * points were not among those delivered). So after the window the source
 * stays subscribed until a point stamped after the window's end arrives,
 * at most [batchWaitMillis], and keeps the intervals that ended inside the
 * window ([SamsungIbiWindow]). A night's window waits up to twelve minutes;
 * a spot HRV, with the screen on and the points coming soon, a short while.
 * The RMSSD rests on at least [minCleanBeats] clean beats.
 */
internal class SamsungIbiSource(
    private val feed: SamsungHeartRateFeed,
    private val debug: DebugProtocol,
    private val batchWaitMillis: Long = BATCH_WAIT_MILLIS,
    private val minCleanBeats: Int = HrvRmssd.MIN_CLEAN_BEATS,
    /** The debug event a finished window is logged as. */
    private val windowEvent: String = "samsung_window",
) : HrvWindowSource, SamsungHeartRateFeed.Subscriber {

    private var handler: Handler? = null
    private var startedAt = 0L
    private val points = ArrayList<IbiPoint>()
    private var failed = false

    /** The platform's connection was lost inside this window: its points have a hole, so it gives no result. */
    private var interrupted = false
    private var waiting: (() -> Unit)? = null
    private var waitingFor = 0L
    private var subscribed = false

    /** Whether the last window ended with a platform error or no point at all: the platform is not serving. */
    override var lastWindowFailed: Boolean = false
        private set

    override val isAvailable: Boolean
        get() = feed.isAvailable

    /** The floor of the window now open: the source's own, or a shorter window's. */
    private var windowFloor = minCleanBeats

    override fun begin(handler: Handler, startMillis: Long, minCleanBeats: Int): Boolean =
        begin(handler, startMillis).also { if (it) windowFloor = minCleanBeats }

    override fun begin(handler: Handler, startMillis: Long): Boolean {
        cancel()
        windowFloor = minCleanBeats
        this.handler = handler
        startedAt = startMillis
        failed = false
        interrupted = false
        subscribed = feed.subscribe(this, handler)
        return subscribed
    }

    override fun onPoints(points: List<IbiPoint>) {
        if (subscribed && this.points.size < MAX_POINTS) this.points += points
        // The window is covered once a point from after its end has come in.
        if (waitingFor != 0L && points.any { it.epochMillis >= waitingFor }) waiting?.invoke()
    }

    override fun onError() {
        failed = true
    }

    override fun onInterrupted() {
        interrupted = true
    }

    override fun finish(endMillis: Long, onResult: (NightWindowResult) -> Unit) {
        val workerHandler = handler
        if (!subscribed || workerHandler == null) return onResult(NightWindowResult(null))
        val askedAt = SystemClock.elapsedRealtime()
        var done = false
        val deliver = deliver@{
            if (done) return@deliver
            done = true
            workerHandler.removeCallbacksAndMessages(FLUSH_TOKEN)
            val intervals = SamsungIbiWindow.intervals(points, startedAt, endMillis)
            val hadError = failed
            lastWindowFailed = hadError || points.isEmpty()
            // A hole is no failure of the platform ([lastWindowFailed] stays as it is), but the window is not judged across it.
            val broken = hadError || interrupted
            val result = if (broken) null else HrvRmssd.ofIntervals(intervals, windowFloor)
            val (times, values) = SamsungIbiWindow.timedIntervals(points, startedAt, endMillis)
            val breathing = if (broken) null else RespiratoryRate.fromIntervalSeries(times, values)
            debug.event(
                "NightHrv", windowEvent,
                "startedAt" to startedAt,
                "waitMs" to SystemClock.elapsedRealtime() - askedAt,
                "points" to points.size,
                "intervals" to intervals.size,
                "flagged" to intervals.count { it.isNaN() },
                "error" to hadError,
                "interrupted" to interrupted,
                "rmssd" to result?.rmssdMillis,
                "beats" to result?.beatCount,
                "rr" to breathing?.breathsPerMinute,
                "rrShare" to breathing?.peakShare,
            )
            cancel()
            onResult(NightWindowResult(result, breathing?.breathsPerMinute, if (breathing != null) 1 else 0))
        }
        if (points.any { it.epochMillis >= endMillis }) return deliver()
        waiting = deliver
        waitingFor = endMillis
        // A flush may still bring the newest points sooner; the answer itself is not waited for.
        feed.flush()
        workerHandler.postAtTime(deliver, FLUSH_TOKEN, SystemClock.uptimeMillis() + batchWaitMillis)
    }

    override fun cancel() {
        if (subscribed) feed.unsubscribe(this)
        subscribed = false
        waiting = null
        waitingFor = 0L
        handler?.removeCallbacksAndMessages(FLUSH_TOKEN)
        points.clear()
        startedAt = 0L
    }

    private companion object {
        val FLUSH_TOKEN = Any()

        /** The platform's batches came up to ten minutes late; past this the points in hand are used. */
        const val BATCH_WAIT_MILLIS = 12L * 60 * 1000

        /** One point a second for the window and the wait, plus the history the first point carries. */
        const val MAX_POINTS = 3_000
    }
}
