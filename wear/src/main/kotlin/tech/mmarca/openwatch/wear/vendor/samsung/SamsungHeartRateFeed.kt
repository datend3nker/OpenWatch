package tech.mmarca.openwatch.wear.vendor.samsung

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import tech.mmarca.healthcalculations.signal.IbiPoint
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.sources.SourceFailure

/**
 * The one connection this app holds to the Samsung Health Platform, shared
 * by everything that reads it: the heart rate tracker (the heart rate
 * recorder and the HRV window) and the other trackers (skin temperature, SpO2). The
 * platform keeps one client per package, so a second binding of its own
 * would be no gain; one binding with one tracker per type is what it serves.
 *
 * A type runs while at least one subscriber of it is in, the binding while
 * any type runs. Each delivery is handed to every subscriber of its type on
 * that subscriber's own handler. [subscribe], [unsubscribe] and [flush] may
 * be called from any thread.
 *
 * A refusal of this app ([SourceFailure.NOT_PERMITTED]) is noted in [access]
 * for the settings to show, and the first delivery of any tracker clears it.
 */
internal class SamsungHeartRateFeed(
    private val context: Context,
    private val debug: DebugProtocol,
    /** Read on the feed's own thread only: its first read loads a file. */
    private val access: () -> SamsungPlatformAccess,
) {

    interface Subscriber {
        fun onPoints(points: List<IbiPoint>)

        /** The flush asked for has been answered: every point held until then was delivered. */
        fun onFlushed() = Unit

        /** The platform refused, failed or went away; the subscription stays and may recover. */
        fun onError() = Unit

        /** The platform's connection was lost and may come back: nothing is delivered until it does. */
        fun onInterrupted() = Unit
    }

    /** A reader of one other tracker type (skin temperature, SpO2): the raw points, decoded by the reader. */
    fun interface RawSubscriber {
        fun onRawPoints(points: List<RawPoint>)

        /** The flush asked for has been answered, or could not be asked. */
        fun onFlushed() = Unit

        /** The tracker failed, and why: the platform refused this app, or anything else. */
        fun onError(failure: SourceFailure) = Unit

        /** The platform's connection was lost and may come back: nothing is delivered until it does. */
        fun onInterrupted() = Unit
    }

    private val lock = Any()
    private val subscribers = LinkedHashMap<Subscriber, Handler>()
    private val rawSubscribers = LinkedHashMap<String, LinkedHashMap<RawSubscriber, Handler>>()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var platform: SamsungHealthPlatform? = null
    private val startedAt = HashMap<String, Long>()
    private val delivered = HashSet<String>()
    // Per tracker type, on the feed's own thread: the platform also answers a flush nobody asked for.
    private val flushAskedAt = HashMap<String, Long>()

    val isAvailable: Boolean = SamsungHealthPlatform.isInstalled(context)

    /** Joins the heart rate and starts its tracker if this is the first. False when the platform refused the bind. */
    fun subscribe(subscriber: Subscriber, handler: Handler): Boolean = synchronized(lock) {
        subscribers[subscriber] = handler
        if (!ensurePlatform()) {
            subscribers.remove(subscriber)
            return false
        }
        if (subscribers.size == 1) track(SamsungHealthPlatform.TRACKER_HEART_RATE, subscriber.javaClass.simpleName)
        true
    }

    fun unsubscribe(subscriber: Subscriber) = synchronized(lock) {
        if (subscribers.remove(subscriber) == null || subscribers.isNotEmpty()) return
        untrack(SamsungHealthPlatform.TRACKER_HEART_RATE)
    }

    /**
     * Joins tracker [type] and starts it if this is its first reader. False when the platform refused the bind.
     * [profile], [ppgColours] and [exercise] are the first reader's: they are what the tracker is created with.
     */
    fun subscribeRaw(
        type: String,
        subscriber: RawSubscriber,
        handler: Handler,
        profile: SamsungHealthPlatform.UserProfile? = null,
        ppgColours: List<String> = emptyList(),
        exercise: String? = null,
    ): Boolean = synchronized(lock) {
        val readers = rawSubscribers.getOrPut(type) { LinkedHashMap() }
        readers[subscriber] = handler
        if (!ensurePlatform()) {
            readers.remove(subscriber)
            return false
        }
        if (readers.size == 1) track(type, subscriber.javaClass.simpleName, profile, ppgColours, exercise)
        true
    }

    fun unsubscribeRaw(type: String, subscriber: RawSubscriber) = synchronized(lock) {
        val readers = rawSubscribers[type] ?: return
        if (readers.remove(subscriber) == null || readers.isNotEmpty()) return
        rawSubscribers.remove(type)
        untrack(type)
    }

    /** Asks the platform for the points of [type] it still batches. False when the tracker is not connected. */
    fun flush(type: String = SamsungHealthPlatform.TRACKER_HEART_RATE): Boolean = synchronized(lock) {
        val client = platform ?: return false
        val workerHandler = handler ?: return false
        // The platform is driven from the feed's own thread; the answer arrives as onFlushed.
        workerHandler.post {
            val asked = client.flush(type)
            if (asked) flushAskedAt[type] = SystemClock.elapsedRealtime() else flushAskedAt.remove(type)
            debug.event("SamsungFeed", "flush_asked", "type" to type, "ok" to asked)
            if (!asked) flushed(type)
        }
        true
    }

    /**
     * Tells tracker [type] its exercise's [state] (`START`, `STOP`), on the feed's own thread.
     * False when the platform is not bound; a refused call is only counted in the debug log.
     */
    fun exerciseState(type: String, state: String): Boolean = onPlatform { client ->
        val sent = client.exerciseState(type, state)
        debug.event("SamsungFeed", "exercise_state", "type" to type, "state" to state, "ok" to sent)
    }

    /** Hands tracker [type] the wearer's cadence at [epochMillis], on the feed's own thread. False when the platform is not bound. */
    fun exerciseData(type: String, stepsPerMinute: Float, epochMillis: Long): Boolean = onPlatform { client ->
        if (!client.exerciseData(type, stepsPerMinute, epochMillis)) debug.event("SamsungFeed", "exercise_data_refused", "type" to type)
    }

    private fun onPlatform(block: (SamsungHealthPlatform) -> Unit): Boolean = synchronized(lock) {
        val client = platform ?: return false
        val workerHandler = handler ?: return false
        workerHandler.post { block(client) }
        true
    }

    // Under the lock.

    private fun ensurePlatform(): Boolean {
        if (platform != null) return true
        val worker = HandlerThread("SamsungHeartRateFeed").apply { start() }
        val workerHandler = Handler(worker.looper)
        val client = SamsungHealthPlatform(context, workerHandler, onError = { failed(null, SourceFailure.OTHER) }, onInterrupted = ::interrupted)
        if (!client.start()) {
            worker.quitSafely()
            debug.event("SamsungFeed", "bind_refused")
            return false
        }
        thread = worker
        handler = workerHandler
        platform = client
        return true
    }

    private fun track(
        type: String,
        by: String,
        profile: SamsungHealthPlatform.UserProfile? = null,
        ppgColours: List<String> = emptyList(),
        exercise: String? = null,
    ) {
        val client = platform ?: return
        startedAt[type] = SystemClock.elapsedRealtime()
        delivered -= type
        val tracker = when (type) {
            SamsungHealthPlatform.TRACKER_HEART_RATE -> SamsungHealthPlatform.Tracker(
                onPoints = { raw -> deliverHeartRate(raw.map { it.toHeartRatePoint() }) },
                onFlushed = { flushed(type) },
                onError = { failure -> failed(type, failure) },
            )
            else -> SamsungHealthPlatform.Tracker(
                onPoints = { raw -> deliverRaw(type, raw) },
                onFlushed = { flushed(type) },
                onError = { failure -> failed(type, failure) },
                profile = profile,
                ppgColours = ppgColours,
                exercise = exercise,
            )
        }
        handler?.post { client.track(type, tracker) }
        debug.event("SamsungFeed", "started", "type" to type, "subscriber" to by)
    }

    private fun untrack(type: String) {
        val client = platform ?: return
        val workerHandler = handler ?: return
        debug.event("SamsungFeed", "stopped", "type" to type, "ranMs" to SystemClock.elapsedRealtime() - (startedAt[type] ?: 0L))
        val last = subscribers.isEmpty() && rawSubscribers.isEmpty()
        val worker = thread
        workerHandler.post {
            client.untrack(type)
            if (last) client.stop()
        }
        if (last) {
            platform = null
            handler = null
            thread = null
            worker?.quitSafely()
        }
    }

    // The callbacks below run on the feed's own thread.

    private fun firstDelivery(type: String, points: Int, intervals: Int) {
        if (!delivered.add(type)) return
        access().served()
        debug.event(
            "SamsungFeed", "first_delivery",
            "type" to type,
            "afterMs" to SystemClock.elapsedRealtime() - (startedAt[type] ?: 0L),
            "points" to points,
            "intervals" to intervals,
        )
    }

    private fun deliverHeartRate(points: List<IbiPoint>) {
        if (points.isEmpty()) return
        val now = System.currentTimeMillis()
        firstDelivery(SamsungHealthPlatform.TRACKER_HEART_RATE, points.size, points.sumOf { it.intervalsMillis.size })
        debug.count("samsung.deliveries")
        debug.count("samsung.points", points.size.toLong())
        debug.count("samsung.intervals", points.sumOf { it.intervalsMillis.size }.toLong())
        points.minOfOrNull { it.epochMillis }?.let { debug.max("samsung.lagMs.max", now - it) }
        forEach { it.onPoints(points) }
    }

    private fun deliverRaw(type: String, points: List<RawPoint>) {
        if (points.isEmpty()) return
        firstDelivery(type, points.size, 0)
        debug.count("samsung.points.$type", points.size.toLong())
        val targets = synchronized(lock) { rawSubscribers[type]?.toList().orEmpty() }
        for ((subscriber, target) in targets) target.post { subscriber.onRawPoints(points) }
    }

    private fun flushed(type: String) {
        // Taken once: an answer nobody asked for must not read as a late answer to the last ask.
        val asked = flushAskedAt.remove(type)
        debug.event(
            "SamsungFeed", "flush_done",
            "type" to type, "afterMs" to asked?.let { SystemClock.elapsedRealtime() - it }, "asked" to (asked != null),
        )
        if (type == SamsungHealthPlatform.TRACKER_HEART_RATE) return forEach { it.onFlushed() }
        val readers = synchronized(lock) { rawSubscribers[type]?.toList().orEmpty() }
        for ((subscriber, target) in readers) target.post { subscriber.onFlushed() }
    }

    /** A tracker's failure ([type]), or the binding's (null), which hits every tracker. */
    private fun failed(type: String?, failure: SourceFailure) {
        debug.event("SamsungFeed", "error", "type" to type, "why" to failure.name.lowercase())
        if (failure == SourceFailure.NOT_PERMITTED) access().refusedNow()
        if (type == null || type == SamsungHealthPlatform.TRACKER_HEART_RATE) forEach { it.onError() }
        if (type != SamsungHealthPlatform.TRACKER_HEART_RATE) {
            val readers = synchronized(lock) {
                rawSubscribers.filterKeys { type == null || it == type }.values.flatMap { it.toList() }
            }
            for ((subscriber, target) in readers) target.post { subscriber.onError(failure) }
        }
    }

    /** The binding was lost and may come back: every reader is told of the gap, none of a failure. */
    private fun interrupted() {
        debug.event("SamsungFeed", "interrupted")
        forEach { it.onInterrupted() }
        val readers = synchronized(lock) { rawSubscribers.values.flatMap { it.toList() } }
        for ((subscriber, target) in readers) target.post { subscriber.onInterrupted() }
    }

    private fun forEach(action: (Subscriber) -> Unit) {
        val targets = synchronized(lock) { subscribers.toList() }
        for ((subscriber, target) in targets) target.post { action(subscriber) }
    }
}
