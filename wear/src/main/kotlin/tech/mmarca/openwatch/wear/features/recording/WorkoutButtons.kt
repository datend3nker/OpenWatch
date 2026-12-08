package tech.mmarca.openwatch.wear.features.recording

import android.view.KeyEvent
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The watch's buttons while a workout is on screen. The activity hands every key event here first
 * ([onKey]); the running workout's screen says what a short press does ([listener]) for as long as
 * it shows.
 *
 * A held button does nothing: the system takes a long press for its own shortcuts on most watches.
 * There is no lock of the app's own: the watch's water lock (the quick settings on a Galaxy Watch,
 * Wear OS 6's on a Pixel Watch) keeps water on the glass from the workout, and the system unlocks it.
 */
internal class WorkoutButtons {

    private val presses = ButtonPresses()

    /** What a short press does, set by the running workout's screen; null while it is not shown. */
    var listener: (() -> Unit)? = null

    /** True when the event was a workout's button press, which then goes no further (not back, for one). */
    fun onKey(event: KeyEvent): Boolean {
        val target = listener ?: return false
        if (!presses.reads(event.keyCode)) return false
        val press = when {
            event.isCanceled -> null.also { presses.cancel() }
            event.action == KeyEvent.ACTION_DOWN -> presses.onDown(event.keyCode, event.eventTime, event.repeatCount)
            event.action == KeyEvent.ACTION_UP -> presses.onUp(event.keyCode, event.eventTime)
            else -> null
        }
        if (press == ButtonPresses.Press.SHORT) target()
        return true
    }
}

/** The activity's [WorkoutButtons]; a preview and a test have one of their own. */
internal val LocalWorkoutButtons = staticCompositionLocalOf { WorkoutButtons() }
