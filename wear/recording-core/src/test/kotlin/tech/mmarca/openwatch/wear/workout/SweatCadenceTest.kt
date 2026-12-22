package tech.mmarca.openwatch.wear.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SweatCadenceTest {

    private val t0 = 1_794_000_000_000L
    private val cadence = SweatCadence()

    private fun at(seconds: Int) = t0 + seconds * 1_000L

    @Test fun `a full minute gives its steps per minute, and the next minute starts where it ended`() {
        assertNull(cadence.next(at(0), 100, paused = false))
        assertNull(cadence.next(at(59), 260, paused = false))
        assertEquals(165f, cadence.next(at(60), 265, paused = false)!!, 0.01f)
        assertNull(cadence.next(at(90), 340, paused = false))
        assertEquals(150f, cadence.next(at(120), 415, paused = false)!!, 0.01f)
    }

    @Test fun `a late tick spreads the steps over the time that really passed`() {
        cadence.next(at(0), 0, paused = false)
        assertEquals(120f, cadence.next(at(75), 150, paused = false)!!, 0.01f)
    }

    @Test fun `a pause ends the window and the minute after it starts afresh`() {
        cadence.next(at(0), 0, paused = false)
        assertNull(cadence.next(at(30), 80, paused = true))
        assertNull(cadence.next(at(200), 80, paused = true))
        assertNull(cadence.next(at(201), 80, paused = false))
        assertNull(cadence.next(at(250), 200, paused = false))
        assertEquals(170f, cadence.next(at(261), 250, paused = false)!!, 0.01f)
    }

    @Test fun `no step count yet gives nothing until one has filled a minute`() {
        assertNull(cadence.next(at(0), null, paused = false))
        assertNull(cadence.next(at(61), null, paused = false))
        assertNull(cadence.next(at(62), 10, paused = false))
        assertEquals(100f, cadence.next(at(122), 110, paused = false)!!, 0.01f)
    }

    @Test fun `a jump of credited steps is no cadence, and the minute after it is`() {
        cadence.next(at(0), 0, paused = false)
        assertNull(cadence.next(at(60), 2_000, paused = false))
        assertEquals(160f, cadence.next(at(120), 2_160, paused = false)!!, 0.01f)
    }

    @Test fun `a minute the step counter had not delivered yet is averaged with the burst after it`() {
        cadence.next(at(0), 0, paused = false)
        assertNull(cadence.next(at(60), 0, paused = false))
        assertEquals(160f, cadence.next(at(120), 320, paused = false)!!, 0.01f)
    }

    @Test fun `a standstill of three minutes is a cadence of zero`() {
        cadence.next(at(0), 50, paused = false)
        assertNull(cadence.next(at(120), 50, paused = false))
        assertEquals(0f, cadence.next(at(180), 50, paused = false)!!, 0.01f)
    }
}
