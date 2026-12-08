package tech.mmarca.openwatch.wear.features.recording

import android.view.KeyEvent

/**
 * Tells a short press of a watch button from a long one, from the key events the activity sees.
 *
 * A long press is one held for [LONG_PRESS_MILLIS]; it is reported once, while the button is still
 * held if the key repeats, else when it is let go. A short press is reported when the button is
 * let go before that. The buttons are the back key and the stem keys: the system keeps the home key
 * for itself, no app receives it.
 */
internal class ButtonPresses {

    enum class Press { SHORT, LONG }

    private var downCode: Int? = null
    private var downAt = 0L
    private var longReported = false

    /** Whether [keyCode] is a button this reads. */
    fun reads(keyCode: Int): Boolean = keyCode in BUTTONS

    /** A key went down at [eventMillis], [repeat] times repeated; a long press once it is held long enough. */
    fun onDown(keyCode: Int, eventMillis: Long, repeat: Int): Press? {
        if (repeat == 0 || downCode != keyCode) {
            downCode = keyCode
            downAt = eventMillis
            longReported = false
            return null
        }
        if (longReported || eventMillis - downAt < LONG_PRESS_MILLIS) return null
        longReported = true
        return Press.LONG
    }

    /** The system took the held key (a long-press shortcut): no press comes of it. */
    fun cancel() {
        downCode = null
        longReported = false
    }

    /** The key went up at [eventMillis]: the press it ends, if it was not reported already. */
    fun onUp(keyCode: Int, eventMillis: Long): Press? {
        if (downCode != keyCode) return null
        downCode = null
        if (longReported) return null
        return if (eventMillis - downAt >= LONG_PRESS_MILLIS) Press.LONG else Press.SHORT
    }

    companion object {
        /** A button held this long was no tap: the watch's own long-press shortcuts start about here. */
        const val LONG_PRESS_MILLIS = 1_500L

        val BUTTONS = setOf(
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_STEM_PRIMARY,
            KeyEvent.KEYCODE_STEM_1,
            KeyEvent.KEYCODE_STEM_2,
            KeyEvent.KEYCODE_STEM_3,
        )
    }
}
