package tech.mmarca.openwatch.wear.workout

/**
 * The cadence a sweat loss estimate is handed while a run or a walk goes on: the steps per minute
 * over each full [intervalMillis] the workout ran, from the workout's own step count (a window that
 * saw no step waits for the next burst of the step counter, which delivers in bursts). A pause, or
 * a moment with no step count yet, ends the window: the minutes around it are not averaged in,
 * and the next window starts when the workout runs again. A window whose steps jumped beyond what
 * feet can do (the steps credited for a start back in time) gives nothing. Pure; the recorder
 * calls [next] on every tick.
 */
class SweatCadence(private val intervalMillis: Long = MINUTE_MILLIS) {

    private var windowStart: Long? = null
    private var stepsAtStart = 0

    /**
     * The workout at [epochMillis], with [steps] counted so far (null before the counter's first
     * reading) and [paused]. The steps per minute when a window has just filled, else null.
     */
    fun next(epochMillis: Long, steps: Int?, paused: Boolean): Float? {
        if (paused || steps == null) {
            windowStart = null
            return null
        }
        val start = windowStart
        if (start == null || epochMillis < start) {
            windowStart = epochMillis
            stepsAtStart = steps
            return null
        }
        val elapsed = epochMillis - start
        if (elapsed < intervalMillis) return null
        val taken = steps - stepsAtStart
        // The step counter delivers in bursts, so a window with no step yet is not a minute of standing
        // still: it stays open, and the burst is averaged over the time it covers. Only a standstill of
        // [MAX_HOLD_MILLIS] is a cadence of zero.
        if (taken == 0 && elapsed < MAX_HOLD_MILLIS) return null
        windowStart = epochMillis
        stepsAtStart = steps
        val perMinute = taken * MINUTE_MILLIS.toFloat() / elapsed
        return perMinute.takeIf { taken >= 0 && it <= MAX_STEPS_PER_MINUTE }
    }

    companion object {
        const val MINUTE_MILLIS: Long = 60_000L

        /** How long a window with no step yet stays open before it counts as standing still. */
        const val MAX_HOLD_MILLIS: Long = 3 * MINUTE_MILLIS

        /** More than this is not a cadence: a sprinter's turnover stays well under it. */
        const val MAX_STEPS_PER_MINUTE: Float = 300f
    }
}
