package tech.mmarca.openwatch.link

import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase

/**
 * When the phone takes a workout over from a watch that is out of reach: the watch has not answered for
 * [graceMillis] while the workout runs. A pause is the wearer's own, so nothing is taken over while it holds.
 * The phone gives the workout back the moment the watch answers again. Pure: the host feeds it the answers
 * of its watch of the state, and the clock.
 */
internal class PhoneFallbackRule(private val graceMillis: Long = GRACE_MILLIS) {
    enum class Step { NONE, ENGAGE, RELEASE }

    private var lastHeard: Long? = null
    private var engaged = false

    /** When the watch was last heard (or the workout was first watched): where the phone's part begins. */
    val silentSince: Long? get() = lastHeard

    val isEngaged: Boolean get() = engaged

    fun observe(nowMillis: Long, reachable: Boolean, phase: RecordedWorkoutPhase?): Step {
        if (reachable) {
            lastHeard = nowMillis
            if (!engaged) return Step.NONE
            engaged = false
            return Step.RELEASE
        }
        val since = lastHeard ?: nowMillis.also { lastHeard = it }
        if (engaged || phase != RecordedWorkoutPhase.RECORDING || nowMillis - since < graceMillis) return Step.NONE
        engaged = true
        return Step.ENGAGE
    }

    /** Forgets what was heard and taken over: the switch went off, or the workout starts over. */
    fun reset() {
        lastHeard = null
        engaged = false
    }

    /** The phone could not take over (no grant, no service): the next silent answer tries again. */
    fun engageFailed() {
        engaged = false
    }

    companion object {
        /** Two missed minutes: longer than a link's redial, shorter than a run's loss worth keeping. */
        const val GRACE_MILLIS = 120_000L
    }
}
