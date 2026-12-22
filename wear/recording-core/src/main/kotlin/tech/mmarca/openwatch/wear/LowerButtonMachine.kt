package tech.mmarca.openwatch.wear

/**
 * What the watch's lower button does while a workout is on screen, so the workout can be run without
 * touching the screen (gloves). Pure: the clock is the caller's, in milliseconds on one base.
 *
 * A press shorter than [RING_DELAY_MILLIS] is a tap and does the phase's short action when the button
 * is let go. A press held past that is no tap: a hold ring starts to fill and the phase's hold action
 * fires once the button has been held for the phase's hold time, whether or not it is let go. Letting
 * go in between cancels, and does nothing; an action that fired is not repeated by the release.
 *
 * | phase      | short press         | hold                            |
 * |------------|---------------------|---------------------------------|
 * | RECORDING  | next page           | pause ([PAUSE_HOLD_MILLIS])     |
 * | PAUSED     | resume              | end the workout ([END_HOLD_MILLIS]) |
 * | ASKING     | measure the recovery| skip it ([SKIP_HOLD_MILLIS])    |
 * | CONFIRMING | close the question  | -                               |
 * | SUMMARY    | done                | -                               |
 */
class LowerButtonMachine {

    enum class Phase { RECORDING, PAUSED, ASKING, CONFIRMING, SUMMARY }

    enum class Action { NEXT_STAGE, NEXT_PAGE, PAUSE, RESUME, END, MEASURE_RECOVERY, SKIP_RECOVERY, CLOSE_QUESTION, DONE }

    /** A hold on its way: the ring fills from [ringFromMillis] to [deadlineMillis], then [action] fires. */
    data class Hold(val ringFromMillis: Long, val deadlineMillis: Long, val action: Action) {
        /** How full the ring is at [now]: 0 until it starts, 1 at the deadline. */
        fun progress(now: Long): Float =
            ((now - ringFromMillis).toFloat() / (deadlineMillis - ringFromMillis)).coerceIn(0f, 1f)
    }

    private var phase = Phase.RECORDING
    private var downAt = 0L
    private var down = false
    private var fired = false

    /** When the last tap that turned a page let go, for the pair window; null when none is waiting. */
    private var tapUpAt: Long? = null
    private var secondOfPair = false

    /** The hold the button is in, or null when it is up, has no hold in this phase, or has fired. */
    var hold: Hold? = null
        private set

    val isDown: Boolean get() = down

    /** The button went down at [now] in [phase]; a repeat of a button already down changes nothing. */
    fun down(now: Long, phase: Phase): Hold? {
        if (down) return hold
        down = true
        fired = false
        downAt = now
        this.phase = phase
        // A press soon after a page-turning tap is the second of a pair; the window only counts while recording.
        val before = tapUpAt
        secondOfPair = phase == Phase.RECORDING && before != null && now - before in 0..DOUBLE_TAP_WINDOW_MILLIS
        tapUpAt = null
        hold = holdOf(phase)?.let { (action, millis) -> Hold(now + RING_DELAY_MILLIS, now + millis, action) }
        return hold
    }

    /** The hold's action once [now] is at its deadline; once per press. */
    fun due(now: Long): Action? {
        val current = hold ?: return null
        if (!down || fired || now < current.deadlineMillis) return null
        fired = true
        hold = null
        return current.action
    }

    /** The button went up at [now]: a tap's action, a late hold's action, or null when it was cancelled or already fired. */
    fun up(now: Long): Action? {
        if (!down) return null
        val late = due(now)
        val held = now - downAt
        val wasFired = fired
        val pair = secondOfPair
        reset()
        val result = when {
            late != null -> late
            wasFired -> null
            pair && held < RING_DELAY_MILLIS -> Action.NEXT_STAGE
            held < RING_DELAY_MILLIS -> shortOf(phase)
            holdOf(phase) == null -> shortOf(phase)
            else -> null
        }
        tapUpAt = if (result == Action.NEXT_PAGE && phase == Phase.RECORDING) now else null
        return result
    }

    /** A press thought down whose release was lost is forgotten; a tap pair waiting stays. */
    fun forgetPress() = reset()

    /** The system took the button (a cancelled event): nothing comes of the press. */
    fun cancel() {
        tapUpAt = null
        reset()
    }

    private fun reset() {
        secondOfPair = false
        down = false
        fired = false
        hold = null
    }

    companion object {
        /** A press held this long is no tap any more: the ring starts. */
        const val RING_DELAY_MILLIS = 300L

        /**
         * A second short tap within this long of the first tap's release, while recording, is a pair: the first tap
         * already turned the page (it is never delayed), the second says "next stage" and the caller turns the page back.
         */
        const val DOUBLE_TAP_WINDOW_MILLIS = 350L

        /** Held from the press: pauses. */
        const val PAUSE_HOLD_MILLIS = 1_000L

        /** Held from the press, while paused: ends the workout. Longer, so it cannot happen by accident. */
        const val END_HOLD_MILLIS = 1_800L

        /** Held from the press, at the recovery question: no recovery. */
        const val SKIP_HOLD_MILLIS = 1_000L

        private fun holdOf(phase: Phase): Pair<Action, Long>? = when (phase) {
            Phase.RECORDING -> Action.PAUSE to PAUSE_HOLD_MILLIS
            Phase.PAUSED -> Action.END to END_HOLD_MILLIS
            Phase.ASKING -> Action.SKIP_RECOVERY to SKIP_HOLD_MILLIS
            Phase.CONFIRMING, Phase.SUMMARY -> null
        }

        private fun shortOf(phase: Phase): Action = when (phase) {
            Phase.RECORDING -> Action.NEXT_PAGE
            Phase.PAUSED -> Action.RESUME
            Phase.ASKING -> Action.MEASURE_RECOVERY
            Phase.CONFIRMING -> Action.CLOSE_QUESTION
            Phase.SUMMARY -> Action.DONE
        }
    }
}
