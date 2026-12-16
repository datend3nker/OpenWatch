package tech.mmarca.openwatch.wear.features.recording

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wear.features.recording.ButtonPresses.Companion.LONG_PRESS_MILLIS
import tech.mmarca.openwatch.wear.features.recording.ButtonPresses.Press

/** A workout's button presses: a short one and a held one told apart, each told once. */
class ButtonPressesTest {

    private val back = KeyEvent.KEYCODE_BACK

    @Test
    fun `a quick press is short, told when the button is let go`() {
        val presses = ButtonPresses()
        assertNull(presses.onDown(back, 1_000, 0))
        assertEquals(Press.SHORT, presses.onUp(back, 1_200))
    }

    @Test
    fun `a held button that repeats is long once, while still held, and not again when let go`() {
        val presses = ButtonPresses()
        presses.onDown(back, 1_000, 0)
        assertNull("not yet", presses.onDown(back, 1_500, 1))
        assertEquals(Press.LONG, presses.onDown(back, 1_000 + LONG_PRESS_MILLIS, 2))
        assertNull(presses.onDown(back, 1_100 + LONG_PRESS_MILLIS, 3))
        assertNull(presses.onUp(back, 1_200 + LONG_PRESS_MILLIS))
    }

    @Test
    fun `a held button that does not repeat is long when let go`() {
        val presses = ButtonPresses()
        presses.onDown(KeyEvent.KEYCODE_STEM_1, 1_000, 0)
        assertEquals(Press.LONG, presses.onUp(KeyEvent.KEYCODE_STEM_1, 1_000 + LONG_PRESS_MILLIS))
    }

    @Test
    fun `a release without its press, or of another button, is no press`() {
        val presses = ButtonPresses()
        assertNull(presses.onUp(back, 1_000))
        presses.onDown(back, 2_000, 0)
        assertNull(presses.onUp(KeyEvent.KEYCODE_STEM_1, 2_100))
    }

    @Test
    fun `a press the system took is no press`() {
        val presses = ButtonPresses()
        presses.onDown(back, 1_000, 0)
        presses.cancel()
        assertNull(presses.onUp(back, 1_000 + LONG_PRESS_MILLIS))
    }

    @Test
    fun `the back key and the stem keys are read, the home key is the system's`() {
        val presses = ButtonPresses()
        assertTrue(presses.reads(back))
        assertTrue(presses.reads(KeyEvent.KEYCODE_STEM_PRIMARY))
        assertFalse(presses.reads(KeyEvent.KEYCODE_HOME))
        assertFalse(presses.reads(KeyEvent.KEYCODE_VOLUME_UP))
    }
}
