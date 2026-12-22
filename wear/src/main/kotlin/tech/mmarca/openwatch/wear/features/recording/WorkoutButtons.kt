package tech.mmarca.openwatch.wear.features.recording

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import tech.mmarca.openwatch.wear.LowerButtonMachine

/**
 * The watch's buttons while a workout is on screen, so it can be run without touching the screen. The
 * lower (back) key is [LowerButtonMachine]'s: a tap turns to the next page, resumes, or is done; a hold
 * pauses, and while paused ends the workout, with a ring that fills while it is held ([hold]). A stem
 * key, on a watch that has one, turns to the next page. The activity hands every key event here first
 * ([onKey]); the screen that shows says what the presses do ([handler]) for as long as it shows, and
 * when none does, the keys go on to the system (back leaves the screen).
 */
internal class WorkoutButtons(private val clock: () -> Long = SystemClock::uptimeMillis) {

    /** What a screen does with the buttons: [phase] says what a lower-button press means, the rest are its answers. */
    class Handler(
        val phase: LowerButtonMachine.Phase,
        val onAction: (LowerButtonMachine.Action) -> Unit,
        val onStem: () -> Unit,
    )

    private val presses = ButtonPresses()
    private val machine = LowerButtonMachine()

    /** Set by the screen that shows; null while none does. */
    var handler: Handler? = null
        set(value) {
            if (value == null) {
                machine.cancel()
                presses.cancel()
                hold = null
            }
            field = value
        }

    /** The lower button's hold on its way, for the ring; null when there is none. */
    var hold: LowerButtonMachine.Hold? by mutableStateOf(null)
        private set

    /** The hold's deadline came: its action fires, the button still down. */
    fun fireDue() {
        val action = machine.due(clock()) ?: return
        hold = null
        handler?.onAction?.invoke(action)
    }

    /** True when the event was a workout's button press, which then goes no further (not back, for one). */
    fun onKey(event: KeyEvent): Boolean {
        val target = handler ?: return false
        if (!presses.reads(event.keyCode)) return false
        if (event.keyCode == KeyEvent.KEYCODE_BACK) lowerButton(event, target) else stemButton(event, target)
        return true
    }

    private fun lowerButton(event: KeyEvent, target: Handler) {
        when {
            event.isCanceled -> {
                machine.cancel()
                hold = null
            }
            event.action == KeyEvent.ACTION_DOWN -> {
                // A fresh press while one is thought down: its release was lost, so it starts again. A repeat
                // of a press that is over (it fired and the screen moved on, or the screen changed) starts nothing.
                if (event.repeatCount == 0) machine.forgetPress() else if (!machine.isDown) return
                hold = machine.down(event.eventTime, target.phase)
            }
            event.action == KeyEvent.ACTION_UP -> {
                val action = machine.up(event.eventTime)
                hold = null
                if (action != null) target.onAction(action)
            }
        }
    }

    private fun stemButton(event: KeyEvent, target: Handler) {
        val press = when {
            event.isCanceled -> null.also { presses.cancel() }
            event.action == KeyEvent.ACTION_DOWN -> presses.onDown(event.keyCode, event.eventTime, event.repeatCount)
            event.action == KeyEvent.ACTION_UP -> presses.onUp(event.keyCode, event.eventTime)
            else -> null
        }
        if (press == ButtonPresses.Press.SHORT) target.onStem()
    }
}

/** The activity's [WorkoutButtons]; a preview and a test have one of their own. */
internal val LocalWorkoutButtons = staticCompositionLocalOf { WorkoutButtons() }
