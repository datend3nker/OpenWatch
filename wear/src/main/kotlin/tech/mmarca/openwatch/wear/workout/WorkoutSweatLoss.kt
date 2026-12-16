package tech.mmarca.openwatch.wear.workout

import android.os.Handler
import android.os.HandlerThread
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.sources.SweatLossSource
import tech.mmarca.openwatch.wearlink.WorkoutSport
import kotlin.math.roundToInt

/**
 * A run's or a walk's sweat loss, for the [WorkoutRecorder]: with the `sweat_loss` setting
 * ([WatchPreferences.sweatLoss]) on, a [source] the watch lists and the wearer's height,
 * weight, sex and birth year from the phone, the estimate starts with the workout, is handed
 * the cadence once a minute while it runs ([SweatCadence]), and its one result, which comes
 * after the stop, is written into the workout's stored header ([WorkoutStore.setSweatLoss]).
 * A discarded workout or a recorder going away cancels it; a workout recovered after the app
 * was killed, and one the watch detected (it begins before its start), have none.
 *
 * The source is spoken to on one thread of its own, kept for the recorder's life, so a result
 * awaited after a workout's thread has ended still lands, and every call to the source comes
 * in order. A new workout started before the last one's result came cancels that result.
 *
 * While a kept workout's result is awaited, the phone is not handed that workout ([awaitedStart]):
 * the phone asks only for workouts after its cursor, so one it took without the result would
 * never be asked for again.
 */
internal class WorkoutSweatLoss(
    private val source: SweatLossSource?,
    private val store: WorkoutStore,
    private val debug: DebugProtocol,
) {
    private val handler: Handler by lazy { Handler(HandlerThread("WorkoutSweatLoss").apply { start() }.looper) }

    /** The running workout's cadence window; null while no estimate runs. Recorder thread. */
    private var cadence: SweatCadence? = null

    /** The start of the kept workout whose result is awaited, and the wall time the wait ends at. */
    @Volatile
    private var awaiting: Pair<Long, Long>? = null

    /** The start of the kept workout whose result is still awaited at [nowMillis], or null. Any thread. */
    fun awaitedStart(nowMillis: Long): Long? = awaiting?.takeIf { (_, until) -> nowMillis < until }?.first

    /** Starts the estimate for a workout of [sport], when everything it needs is there. Recorder thread. */
    fun start(sport: WorkoutSport, settings: WatchPreferences) {
        val estimate = source ?: return
        if (!settings.sweatLoss || sport !in SPORTS) return
        if (!estimate.isListed) {
            debug.event(TAG, "not_listed")
            return
        }
        val profile = settings.bodyProfile()
        val missing = listOf(profile.heightCm, profile.weightKg, profile.sex, profile.birthYear).count { it == null }
        if (missing > 0) {
            debug.event(TAG, "no_profile", "missing" to missing)
            return
        }
        cadence = SweatCadence()
        handler.post {
            val started = estimate.start(handler, profile, walking = sport == WorkoutSport.WALKING)
            debug.event(TAG, "start", "sport" to sport.id, "ok" to started)
        }
    }

    /** The workout at [epochMillis] with [steps] so far and [paused]: hands on a cadence once a minute's window fills. */
    fun onTick(epochMillis: Long, steps: Int?, paused: Boolean) {
        val estimate = source ?: return
        val perMinute = cadence?.next(epochMillis, steps, paused) ?: return
        debug.event(TAG, "cadence", "spm" to perMinute.roundToInt())
        handler.post { estimate.noteCadence(epochMillis, perMinute) }
    }

    /**
     * The workout that began at [startMillis] is about to be stored: from now on the phone is not handed it
     * until its result is written or the wait ends ([finish], [cancel]). Bounded on its own, so a result that
     * never comes holds nothing back for long. Recorder thread.
     */
    fun expect(startMillis: Long) {
        if (source == null || cadence == null) return
        awaiting = startMillis to System.currentTimeMillis() + SweatLossSource.RESULT_WAIT_MILLIS + AWAIT_SLACK_MILLIS
    }

    /** The workout that began at [startMillis] was kept: ends the exercise and writes its result when it comes. */
    fun finish(startMillis: Long) {
        val estimate = source ?: return
        cadence ?: return
        cadence = null
        handler.post {
            estimate.finish { millilitres ->
                awaiting = null
                val kept = millilitres != null && store.setSweatLoss(startMillis, millilitres)
                debug.event(TAG, "result", "measured" to (millilitres != null), "kept" to kept)
            }
        }
    }

    /** The workout was discarded, or the recorder is going away before its stop: no result. */
    fun cancel() {
        val estimate = source ?: return
        cadence ?: return
        cadence = null
        awaiting = null
        handler.post {
            estimate.cancel()
            debug.event(TAG, "cancel")
        }
    }

    private companion object {
        const val TAG = "WorkoutSweatLoss"
        const val AWAIT_SLACK_MILLIS = 10_000L
        val SPORTS = setOf(WorkoutSport.RUNNING, WorkoutSport.WALKING)
    }
}
