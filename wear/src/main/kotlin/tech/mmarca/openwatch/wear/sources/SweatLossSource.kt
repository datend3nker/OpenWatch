package tech.mmarca.openwatch.wear.sources

import android.os.Handler
import tech.mmarca.healthcalculations.preferences.BodyProfile

/**
 * An estimate of the sweat a run or a walk cost, which a watch's own service
 * works out from its sensors, the wearer's body and the cadence the workout
 * hands it, and answers once, after the exercise ended. The workout recorder
 * (`workout/WorkoutSweatLoss`) owns the setting, the cadence and the store; a
 * source speaks to the service, between [start] and [finish] or [cancel].
 *
 * The implementation, chosen in the vendor sources: the Samsung Health
 * Platform's sweat loss tracker (`vendor/samsung/SamsungSweatLossSource`),
 * where the platform lists it.
 */
internal interface SweatLossSource {

    /**
     * Whether this watch lists the estimate. Read again on each call, so a list the watch
     * refreshes later counts without a restart; it reads a file, so not on the main thread.
     */
    val isListed: Boolean

    /**
     * Starts the exercise for [profile]'s wearer, a walk when [walking], else a run; the
     * result arrives on [handler]. False when [profile] lacks the height, the weight, the
     * sex or the birth year, or the service could not be reached.
     */
    fun start(handler: Handler, profile: BodyProfile, walking: Boolean): Boolean

    /** The wearer's steps per minute over the minute up to [epochMillis]. */
    fun noteCadence(epochMillis: Long, stepsPerMinute: Float)

    /**
     * Ends the exercise. [onResult] is called once, on the handler [start] was given, with the
     * estimate in whole millilitres, or null when there is none: the service failed, gave no
     * plausible value, or did not answer within [RESULT_WAIT_MILLIS].
     */
    fun finish(onResult: (Int?) -> Unit)

    /** Drops the exercise without a result: the workout was discarded or the recorder is going away. */
    fun cancel()

    companion object {
        /** How long a result is waited for after the exercise ended. */
        const val RESULT_WAIT_MILLIS = 60_000L
    }
}
