package tech.mmarca.openwatch.wear

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import kotlin.math.roundToInt
import tech.mmarca.openwatch.wear.sources.SkinReading
import tech.mmarca.openwatch.wear.sources.SourceFailure
import tech.mmarca.openwatch.wear.sources.SpotSource
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * Skin temperature, one row per clock minute: the mean of the minute's good
 * points, skin and ambient. The points come from a [SpotSource]: the raw Pixel
 * sensor on a Pixel Watch, the Samsung Health Platform's tracker elsewhere
 * ([WearGraph] chooses). A watch with neither has no skin temperature.
 *
 * Runs while the wearer switched it on ([WearSettings.skinTemperature]): while
 * sleep is held, and [allDay] whenever the watch is worn: where the source can
 * ([tech.mmarca.openwatch.wear.sources.SkinSource.allDay]) and the wearer
 * switched that on too ([WatchPreferences.skinAllDay]). A minute a hold
 * covered goes to the synced night series [WearMetrics.SKIN_TEMPERATURE]; the
 * other minutes recorded all day to the watch-only
 * [WearMetrics.SKIN_TEMPERATURE_DAY], so only nights reach the phone. A hold
 * that [SleepHold] started at night reaches back over the quiet run it waited
 * for, the minutes it judged asleep, and moves them into the night
 * ([onHoldChange]); no other hold reaches back, so no minute the watch saw
 * awake reaches the phone, whether or not the phone can cut the night to a
 * sleep session. In the bench test on a Galaxy Watch7 the
 * tracker delivered nothing; the debug protocol counts what arrives
 * (`samsung.points.SKIN_TEMPERATURE_CONTINUOUS`, `skin.*`).
 */
internal class SkinTemperatureRecorder(
    private val store: MetricStore,
    private val source: SpotSource<SkinReading>,
    private val debug: DebugProtocol,
    /** Whether it records all day on the wrist until the plan says otherwise ([RecorderPlan.Plan.skinAllDay]). */
    allDay: Boolean = false,
    /** Above zero for an on-change source: how long its silence repeats the last value ([SkinMinuteBuffer]). */
    private val holdLastMillis: Long = 0L,
    /** The heart rate's wake-ups, at which the held minutes are written while the watch sleeps. */
    private val wakeSync: SensorWakeSync? = null,
    /** The wall clock; its own but in a test. */
    private val now: () -> Long = System::currentTimeMillis,
) : Recorder {

    private var thread: HandlerThread? = null

    /** Recording all day on the wrist, not only in a sleep hold: its minutes are routed by the holds. As the plan last said. */
    @Volatile private var allDay: Boolean = allDay

    /** The running recording: its own buffer, so a stop's flush never meets the next start's points. */
    @Volatile private var session: Session? = null

    /** When sleep was held, so each minute goes to the series of its own time ([metricFor]). */
    internal val holdWindows = SkinHoldWindows()

    /**
     * A sleep hold started or ended, at [atMillis]. Any thread. Every change is kept in
     * [holdWindows], all-day or not, so a switch to all-day during a hold routes the rest of it to
     * the night, and one off during a hold still sees it end. Recording all day, a start that
     * gives [quietRunStart] (one [SleepHold] made at night, after a quiet run it judged asleep)
     * reaches back to it: the minutes already written to the day series since move to the night
     * series, in one transaction, on the recorder's thread so no write of those minutes runs
     * between. Any other start, bedtime mode's or one by day, reaches back to nothing: its minutes
     * before the hold may be awake, and the phone cannot always cut them (without the sleep grant,
     * or on a night with no sleep session). Recording only in holds, there is nothing to move.
     */
    fun onHoldChange(holding: Boolean, atMillis: Long, quietRunStart: Long? = null) {
        val from = if (holding && allDay) minOf(quietRunStart ?: atMillis, atMillis) else atMillis
        holdWindows.onHoldChange(holding, from)
        if (from == atMillis) return
        val move = Runnable { moveToNight(from, atMillis) }
        if (session?.handler?.post(move) != true) move.run()
    }

    private fun moveToNight(fromMillis: Long, untilMillis: Long) {
        val moved = store.move(WearMetrics.SKIN_TEMPERATURE_DAY, WearMetrics.SKIN_TEMPERATURE, fromMillis, untilMillis)
        if (moved == null) debug.event("Skin", "reach_back_failed") else if (moved > 0) debug.count("skin.reachBack", moved.toLong())
    }

    val isAvailable: Boolean
        get() = source.isAvailable

    override val isRunning: Boolean
        get() = thread != null

    override fun apply(plan: RecorderPlan.Plan) {
        // A stop first, so its flush routes the open minutes as they were recorded: by day to the
        // day series, not to the night because the same plan switched all-day off.
        if (!plan.skinTemperature) stop()
        allDay = plan.skinAllDay
        setEnabled(plan.skinTemperature)
    }

    /** Starts or stops the recorder. Main thread. */
    fun setEnabled(enabled: Boolean) {
        if (enabled && source.isAvailable) start() else stop()
    }

    private fun start() {
        if (thread != null) return
        val worker = HandlerThread("SkinTemperatureRecorder").apply { start() }
        val next = Session(Handler(worker.looper), SkinMinuteBuffer(holdLastMillis))
        if (!source.start(next.handler, next)) {
            worker.quitSafely()
            return
        }
        thread = worker
        session = next
        if (holdLastMillis > 0L) {
            next.handler.postDelayed(next.tick, TICK_MILLIS)
            wakeSync?.onEachWake(next.onWake)
        }
        Log.i(TAG, "Skin temperature on")
    }

    override fun stop() {
        val worker = thread ?: return
        val ending = session
        val endingAllDay = allDay
        source.stop()
        ending?.let { wakeSync?.removeWakeListener(it.onWake) }
        // The open minute is written before the thread ends: quitSafely runs what is posted first.
        ending?.handler?.let { handler ->
            handler.removeCallbacks(ending.tick)
            handler.post { write(ending.buffer.flush(now()), endingAllDay) }
        }
        worker.quitSafely()
        thread = null
        session = null
        Log.i(TAG, "Skin temperature off")
    }

    /** One recording's sink, on its own worker thread. */
    private inner class Session(val handler: Handler, val buffer: SkinMinuteBuffer) : SpotSource.Sink<SkinReading> {

        /**
         * Writes the held minutes as time passes, while the watch is awake. A minute behind: in doze
         * this stalled delay fires at some wake-up, while the points that waited for it still arrive.
         */
        val tick: Runnable = object : Runnable {
            override fun run() {
                write(buffer.tick(now() - TICK_MILLIS))
                handler.postDelayed(this, TICK_MILLIS)
            }
        }

        /** When the previous heart rate wake-up came; 0 before the first. Its own thread only. */
        private var previousWakeAt = 0L

        /**
         * The same at each heart rate wake-up, where in doze the [tick]'s delay stalls: it counts
         * only the awake milliseconds. Up to the previous wake-up, not to now: a point the sensor
         * took since waits in its buffer for this wake-up and may reach this thread after the tick,
         * and its minute must not be written first with the value held before it.
         */
        val onWake = Runnable {
            handler.post {
                val before = previousWakeAt
                previousWakeAt = now()
                if (before > 0L) write(buffer.tick(before))
            }
        }

        override fun onError(failure: SourceFailure) {
            debug.event("Skin", if (failure == SourceFailure.NOT_PERMITTED) "not_permitted" else "tracker_error")
        }

        override fun onReadings(readings: List<SkinReading>) {
            debug.count("skin.points", readings.size.toLong())
            write(buffer.add(readings))
        }
    }

    /** Each closed minute once, into the series its own time belongs to, recording [allDay] or not. */
    private fun write(rows: List<WearLinkProtocol.SkinMinute>, allDay: Boolean = this.allDay) {
        if (rows.isEmpty()) return
        debug.count("skin.rows", rows.size.toLong())
        val now = now()
        for ((metric, inMetric) in rows.groupBy { metricFor(it.epochMillis, allDay, holdWindows) }) {
            store.putAll(metric, inMetric)
            store.prune(metric, now)
        }
    }

    companion object {
        private const val TAG = "SkinTemperatureRecorder"
        private const val MINUTE_MILLIS = 60_000L

        /** How often the held minutes are written while the source is silent. */
        private const val TICK_MILLIS = MINUTE_MILLIS

        /**
         * What a minute with no ambient at all stamps into the row. The wire
         * line demands an ambient value in range, and the raw Pixel skin
         * channel is skin-only; the placeholder is for the round-trip check
         * and the phone's parser only — [tech.mmarca.openwatch.devices.wearos.WearSeries]
         * maps just the skin Celsius into Health Connect, so the phone side
         * discards ambient and this number never reaches it. Mid-range keeps
         * it inside the protocol's bounds whatever a future reader assumes.
         */
        internal const val PLACEHOLDER_AMBIENT100 = 2300

        /**
         * Where the minute starting at [minuteStart] goes: the synced night series when a sleep
         * hold covered it, or always when not recording [allDay]; the watch-only day
         * series otherwise.
         * By the minute's own time, not the batch's: points wait in the sensor's FIFO and a batch
         * can land after the hold started or ended.
         */
        internal fun metricFor(minuteStart: Long, allDay: Boolean, holds: SkinHoldWindows) =
            if (!allDay || holds.isHeld(minuteStart)) WearMetrics.SKIN_TEMPERATURE else WearMetrics.SKIN_TEMPERATURE_DAY

        /** The minutes the good points fall in, each the mean of its points. Pure. */
        internal fun minutes(points: List<SkinReading>): List<WearLinkProtocol.SkinMinute> =
            points.filter { it.measured && !it.skinCelsius.isNaN() }
                .groupBy { it.epochMillis - it.epochMillis % MINUTE_MILLIS }
                .mapNotNull { (minute, inMinute) ->
                    val skin = (inMinute.map { it.skinCelsius }.average() * 100).roundToInt()
                    // Average only the minutes' real ambients; a skin-only channel says nothing about ambient.
                    val ambients = inMinute.map { it.ambientCelsius }.filter { !it.isNaN() }
                    val ambient = if (ambients.isEmpty()) PLACEHOLDER_AMBIENT100 else (ambients.average() * 100).roundToInt()
                    val row = WearLinkProtocol.SkinMinute(minute, skin, ambient)
                    row.takeIf { WearLinkProtocol.parseSkinMinute(WearLinkProtocol.formatSkinMinute(it)) != null }
                }
                .sortedBy { it.epochMillis }
    }
}

/**
 * Collects skin points until their minute closes, so a minute is written once, as the mean of all
 * its points, however the source hands them over: the Pixel sensor one at a time, the Samsung
 * tracker in batches. A minute closes when a point of a later minute arrives, at [tick] once its
 * time has passed, or at [flush].
 *
 * With [holdLastMillis] above zero the source is on-change (the Pixel sensor reports a 0.2 °C
 * step, and on a steady night can stay silent for most of an hour): its silence means the value
 * stands, so each silent minute repeats the last real reading, up to [holdLastMillis] after it.
 * The held minutes are written as time passes ([tick]), so a phone syncing inside a silence finds
 * them. A point that gives no row (one the sensor does not stand behind, or out of range) ends
 * the hold, and so does [flush] at the recorder's stop (off the wrist). One buffer per recording,
 * owned by its worker thread; not thread-safe.
 */
internal class SkinMinuteBuffer(private val holdLastMillis: Long = 0L) {

    private val pending = ArrayList<SkinReading>()

    /** The newest real reading that gave a row, which silent minutes repeat; null when nothing stands. */
    private var last: SkinReading? = null

    /** The newest minute written, by a row or a fill: the next fill starts after it. */
    private var writtenThrough = Long.MIN_VALUE

    /** Adds [points] and returns the minutes they closed, and the held minutes before the newest, oldest first. */
    fun add(points: List<SkinReading>): List<WearLinkProtocol.SkinMinute> {
        pending += points
        val newest = pending.maxOfOrNull { minuteOf(it.epochMillis) } ?: return emptyList()
        return closeBefore(newest)
    }

    /** The minutes before [nowMillis]'s minute, closed and held: what a sync now should find. */
    fun tick(nowMillis: Long): List<WearLinkProtocol.SkinMinute> = closeBefore(minuteOf(nowMillis))

    /** Every minute still open, the value held up to [nowMillis]'s minute; then empty, nothing standing. */
    fun flush(nowMillis: Long): List<WearLinkProtocol.SkinMinute> {
        val rows = closeBefore(maxOf(minuteOf(nowMillis), (pending.maxOfOrNull { minuteOf(it.epochMillis) } ?: Long.MIN_VALUE) + MINUTE_MILLIS))
        pending.clear()
        last = null
        writtenThrough = Long.MIN_VALUE
        return rows
    }

    /** Closes the pending minutes before [until], each after the held minutes before it, then holds up to [until]. */
    private fun closeBefore(until: Long): List<WearLinkProtocol.SkinMinute> {
        val (closed, open) = pending.partition { minuteOf(it.epochMillis) < until }
        pending.clear()
        pending += open
        val out = ArrayList<WearLinkProtocol.SkinMinute>()
        for ((minute, inMinute) in closed.groupBy { minuteOf(it.epochMillis) }.toSortedMap()) {
            out += held(before = minute)
            val row = SkinTemperatureRecorder.minutes(inMinute).singleOrNull()
            if (row == null) {
                // Nothing the sensor stands behind: the value no longer stands from here.
                last = null
                continue
            }
            out += row
            writtenThrough = maxOf(writtenThrough, minute)
            last = inMinute.filter(::givesRow).maxBy { it.epochMillis }
        }
        out += held(before = until)
        return out
    }

    /** The minutes after [writtenThrough] and before [before] that [last] still stands for, each repeating it. */
    private fun held(before: Long): List<WearLinkProtocol.SkinMinute> {
        val point = last ?: return emptyList()
        if (holdLastMillis <= 0L) return emptyList()
        val from = maxOf(writtenThrough, minuteOf(point.epochMillis)) + MINUTE_MILLIS
        // Measured from the real reading, never from a filled minute.
        val until = minOf(before, minuteOf(point.epochMillis + holdLastMillis) + MINUTE_MILLIS)
        if (from >= until) return emptyList()
        val rows = (from until until step MINUTE_MILLIS).flatMap { minute ->
            SkinTemperatureRecorder.minutes(listOf(SkinReading(minute, point.skinCelsius, point.ambientCelsius, point.measured)))
        }
        writtenThrough = until - MINUTE_MILLIS
        return rows
    }

    /** One test for "counts": the point makes a row. */
    private fun givesRow(point: SkinReading) = SkinTemperatureRecorder.minutes(listOf(point)).isNotEmpty()

    private fun minuteOf(epochMillis: Long) = epochMillis - epochMillis % MINUTE_MILLIS

    private companion object {
        const val MINUTE_MILLIS = 60_000L
    }
}

/**
 * When sleep was held: the starts and ends the sleep recorder reports, the newest [KEEP] kept.
 * Thread-safe: the sleep recorder's thread writes, the skin recorder's reads.
 */
internal class SkinHoldWindows {

    /** Start and end (Long.MAX_VALUE while open) of each hold, oldest first. */
    private val windows = ArrayDeque<LongArray>()

    @Synchronized
    fun onHoldChange(holding: Boolean, atMillis: Long) {
        val open = windows.lastOrNull()?.takeIf { it[1] == Long.MAX_VALUE }
        if (holding) {
            if (open != null) return
            windows.addLast(longArrayOf(atMillis, Long.MAX_VALUE))
            while (windows.size > KEEP) windows.removeFirst()
        } else {
            open?.set(1, atMillis)
        }
    }

    /** Whether a hold covered [epochMillis]. */
    @Synchronized
    fun isHeld(epochMillis: Long): Boolean = windows.any { epochMillis >= it[0] && epochMillis < it[1] }

    private companion object {
        /** More holds than two days bring, the longest a minute waits in a FIFO or a buffer. */
        const val KEEP = 16
    }
}
