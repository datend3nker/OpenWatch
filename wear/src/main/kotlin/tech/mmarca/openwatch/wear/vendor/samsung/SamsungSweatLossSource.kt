package tech.mmarca.openwatch.wear.vendor.samsung

import android.os.Handler
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.sources.SourceFailure
import tech.mmarca.openwatch.wear.sources.SweatLossSource
import kotlin.math.roundToInt

/**
 * The Samsung Health Platform's sweat loss tracker as a [SweatLossSource], through the shared
 * [SamsungHeartRateFeed]: created with the wearer and the exercise (code 1), its exercise started
 * and stopped (code 6) and handed the cadence between (code 7), its one result read from the
 * points after the stop ([outcomeOf]). The listener stays set until the result or
 * [SweatLossSource.RESULT_WAIT_MILLIS] after the stop. Every call and every delivery is on the
 * handler [start] was given. See `docs/engineering/samsung-health-and-privacy.md`.
 */
internal class SamsungSweatLossSource(
    private val feed: SamsungHeartRateFeed,
    /** The platform's kept tracker list ([SamsungTrackerTypes.read]). */
    private val listedTypes: () -> Set<String>,
    private val debug: DebugProtocol = DebugProtocol.off(),
) : SweatLossSource, SamsungHeartRateFeed.RawSubscriber {

    private var handler: Handler? = null
    private var stopped = false

    /** The platform ended the exercise itself (another client started one): no result will come. */
    private var ended = false
    private var onResult: ((Int?) -> Unit)? = null
    private val timeout = Runnable { answer(null) }

    override val isListed: Boolean
        get() = feed.isAvailable && TYPE in listedTypes()

    override fun start(handler: Handler, profile: BodyProfile, walking: Boolean): Boolean {
        val wearer = SamsungHealthPlatform.UserProfile.of(profile) ?: return false
        cancel()
        val exercise = if (walking) SamsungHealthPlatform.EXERCISE_WALKING else SamsungHealthPlatform.EXERCISE_RUNNING
        this.handler = handler
        stopped = false
        ended = false
        if (!feed.subscribeRaw(TYPE, this, handler, profile = wearer, exercise = exercise)) {
            this.handler = null
            return false
        }
        if (!feed.exerciseState(TYPE, SamsungHealthPlatform.EXERCISE_START)) {
            release()
            return false
        }
        return true
    }

    override fun noteCadence(epochMillis: Long, stepsPerMinute: Float) {
        if (handler == null || stopped || ended) return
        feed.exerciseData(TYPE, stepsPerMinute, epochMillis)
    }

    override fun finish(onResult: (Int?) -> Unit) {
        val h = handler ?: return onResult(null)
        stopped = true
        this.onResult = onResult
        val sent = feed.exerciseState(TYPE, SamsungHealthPlatform.EXERCISE_STOP)
        if (!sent || ended) return answer(null)
        h.postDelayed(timeout, SweatLossSource.RESULT_WAIT_MILLIS)
    }

    override fun cancel() {
        if (handler == null) return
        if (!stopped) feed.exerciseState(TYPE, SamsungHealthPlatform.EXERCISE_STOP)
        onResult = null
        release()
    }

    override fun onRawPoints(points: List<RawPoint>) {
        if (handler == null) return
        // Debug build only: what the platform said, so a result never taken can be read back.
        for (raw in points) {
            val point = raw.toSweatLossPoint()
            debug.event(
                TAG, "point", "stopped" to stopped, "status" to point.status, "value" to point.millilitres.takeIf { it.isFinite() },
                "ints" to raw.ints.joinToString(","), "floats" to raw.floats.joinToString(","),
            )
        }
        when (val outcome = outcomeOf(points.map { it.toSweatLossPoint() }, stopped)) {
            is Outcome.Result -> answer(outcome.millilitres)
            Outcome.Ended -> if (stopped) answer(null) else ended = true
            Outcome.Wait -> Unit
        }
    }

    override fun onError(failure: SourceFailure) {
        if (handler == null) return
        debug.event(TAG, "error", "stopped" to stopped, "failure" to failure.name)
        if (stopped) answer(null) else ended = true
    }

    private fun answer(millilitres: Int?) {
        val callback = onResult
        onResult = null
        release()
        callback?.invoke(millilitres)
    }

    private fun release() {
        handler?.removeCallbacks(timeout)
        handler = null
        feed.unsubscribeRaw(TYPE, this)
    }

    /** What a delivery of sweat loss points means. */
    sealed interface Outcome {
        /** Nothing to act on yet. */
        data object Wait : Outcome

        /** The exercise ended without a result: a library error, or another client's start ended it. */
        data object Ended : Outcome

        data class Result(val millilitres: Int) : Outcome
    }

    companion object {
        private const val TYPE = SamsungHealthPlatform.TRACKER_SWEAT_LOSS
        private const val TAG = "SamsungSweatLoss"

        /**
         * A delivery's meaning. Before the stop only an auto-end counts: the points in between
         * are interim errors (an unreliable heart rate, low accuracy) with no value. After it,
         * a point at [SWEAT_LOSS_OK] with a value above zero is the result, rounded to whole
         * millilitres; a library error or an auto-end gives up; any other point is waited past.
         */
        fun outcomeOf(points: List<SweatLossPoint>, stopped: Boolean): Outcome {
            for (point in points) {
                if (point.status == SWEAT_LOSS_AUTO_ENDED) return Outcome.Ended
                if (!stopped) continue
                if (point.status == SWEAT_LOSS_LIBRARY_ERROR) return Outcome.Ended
                val value = point.millilitres
                if (point.status == SWEAT_LOSS_OK && value.isFinite() && value > 0f) return Outcome.Result(value.roundToInt())
            }
            return Outcome.Wait
        }
    }
}
