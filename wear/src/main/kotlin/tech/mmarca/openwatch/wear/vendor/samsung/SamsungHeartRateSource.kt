package tech.mmarca.openwatch.wear.vendor.samsung

import android.os.Handler
import tech.mmarca.healthcalculations.signal.IbiPoint
import tech.mmarca.openwatch.wear.SensorTime
import tech.mmarca.openwatch.wear.sources.HeartRateSource
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * The heart rate from the Samsung Health Platform, through the shared
 * [SamsungHeartRateFeed]. The platform sets its own pace and batching; the
 * interval only switches it on and off. A platform that sends no point
 * within [FIRST_POINT_TIMEOUT_MILLIS], or reports an error, is a failure the
 * recorder answers by falling back to the sensor.
 */
internal class SamsungHeartRateSource(
    private val feed: SamsungHeartRateFeed,
    private val clock: () -> Long = System::currentTimeMillis,
) : HeartRateSource, SamsungHeartRateFeed.Subscriber {

    // On the handler's thread, which is where the feed delivers.
    private var handler: Handler? = null
    private var sink: HeartRateSource.Sink? = null
    private var subscribedAt = 0L
    private var delivered = false
    private var live = false
    private var lastBatchAt = 0L
    private val noDataTask = Runnable { sink?.onFailed("no_data") }

    override val isAvailable: Boolean
        get() = feed.isAvailable

    override fun start(interval: HeartRateInterval, handler: Handler, sink: HeartRateSource.Sink, live: Boolean): Boolean {
        this.handler = handler
        this.sink = sink
        subscribedAt = clock()
        delivered = false
        this.live = live
        lastBatchAt = 0L
        if (!feed.subscribe(this, handler)) {
            this.handler = null
            this.sink = null
            return false
        }
        handler.postDelayed(noDataTask, if (live) LIVE_FIRST_POINT_TIMEOUT_MILLIS else FIRST_POINT_TIMEOUT_MILLIS)
        return true
    }

    override fun stop() {
        handler?.removeCallbacks(noDataTask)
        feed.unsubscribe(this)
        handler = null
        sink = null
    }

    override fun onPoints(points: List<IbiPoint>) {
        val target = sink ?: return
        noteBatch(target)
        if (!delivered && points.any { it.hasHeartRate }) {
            delivered = true
            handler?.removeCallbacks(noDataTask)
        }
        for (point in points) {
            // The first delivery can reach back before the subscription; that part is not this recording.
            if (point.epochMillis < subscribedAt - SensorTime.MAX_EVENT_AGE_MILLIS) continue
            when {
                point.hasHeartRate && point.bpm in WearLinkProtocol.MIN_BPM..WearLinkProtocol.MAX_BPM -> target.onReading(point.epochMillis, point.bpm)
                point.heartRateStatus < 0 -> target.onNoContact(point.epochMillis)
            }
        }
    }

    /**
     * A delivery is a batch the platform woke this process for. Live, the platform delivers about
     * once a second, and batched it may deliver every few seconds, so the other buffers are emptied
     * only as often as a batch would come.
     */
    private fun noteBatch(target: HeartRateSource.Sink) {
        val now = clock()
        if (now - lastBatchAt < BATCH_EVERY_MILLIS) return
        lastBatchAt = now
        target.onBatch()
    }

    /** Asks the platform for the points it still batches: the sleep hold's wake-ups read them before a minute closes. */
    override fun flush() {
        if (sink != null) feed.flush()
    }

    override fun onError() {
        sink?.onFailed("error")
    }

    private companion object {
        /**
         * The platform's first point came after 125 s on a fresh boot, and with the screen off it batches by
         * about five minutes (first deliveries clustered at 299 to 300 s), so a point a second late would
         * have switched the source off for the rest of the session. Past two batches it is taken as silent.
         */
        const val FIRST_POINT_TIMEOUT_MILLIS = 10L * 60 * 1000

        /** [FIRST_POINT_TIMEOUT_MILLIS] is for the screen-off batching; a live read (a workout) waits no longer than that batch. */
        const val LIVE_FIRST_POINT_TIMEOUT_MILLIS = 5L * 60 * 1000

        /**
         * How often a delivery counts as a batch: the batched heart rate's latency (`BatchingProfile`, 40 s). Live, the
         * platform delivers every second; batched, it delivers more often than that with the screen on or when asked
         * to flush (the sleep minutes' 30-second flush), and each batch is a flush of every batched sensor.
         */
        const val BATCH_EVERY_MILLIS = 40_000L
    }
}
