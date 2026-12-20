package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WearLinkWorkoutLinesTest {

    private val t = 1_700_000_000_000L

    @Test fun `a header round-trips with and without its optional totals`() {
        val full = WearLinkWorkout(t, t + 60_000, 56, 4000, 3210, 420)
        assertEquals("WO 1700000000000 1700000060000 56 4000 3210 420", WearLinkWorkoutLines.formatHeader(full))
        assertEquals(full, WearLinkWorkoutLines.parseHeader(WearLinkWorkoutLines.formatHeader(full)))

        val bare = WearLinkWorkout(t, t + 60_000, 70, null, null, null)
        assertEquals("WO 1700000000000 1700000060000 70 - - -", WearLinkWorkoutLines.formatHeader(bare))
        assertEquals(bare, WearLinkWorkoutLines.parseHeader(WearLinkWorkoutLines.formatHeader(bare)))
    }

    @Test fun `a header round-trips its sweat loss, and an old seven-field header reads without one`() {
        val sweaty = WearLinkWorkout(t, t + 60_000, 56, 4000, 3210, 420, sweatLossMl = 850)
        assertEquals("WO 1700000000000 1700000060000 56 4000 3210 420 850", WearLinkWorkoutLines.formatHeader(sweaty))
        assertEquals(sweaty, WearLinkWorkoutLines.parseHeader(WearLinkWorkoutLines.formatHeader(sweaty)))

        val old = WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 79 1200 - -")
        assertEquals(WearLinkWorkout(t, t + 60_000, 79, 1200, null, null), old)
        assertNull(old?.sweatLossMl)
        assertEquals(old, WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 79 1200 - - -"))
    }

    @Test fun `a header names a sport its type does not, and an old header reads without one`() {
        val xc = WearLinkWorkout(t, t + 60_000, 61, null, 5000, 120, sportId = "xc_skating")
        assertEquals("WO 1700000000000 1700000060000 61 - 5000 120 - - xc_skating", WearLinkWorkoutLines.formatHeader(xc))
        assertEquals(xc, WearLinkWorkoutLines.parseHeader(WearLinkWorkoutLines.formatHeader(xc)))

        val both = xc.copy(sweatLossMl = 300, goal = "dist:5000", sportId = "xc_classic")
        assertEquals(both, WearLinkWorkoutLines.parseHeader(WearLinkWorkoutLines.formatHeader(both)))

        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 61 - 5000 120")?.sportId)
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 61 - 5000 120 - - nonsense")?.sportId)
    }

    @Test fun `a sweat loss out of range is refused`() {
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 56 - - - -5"))
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 56 - - - ${WearLinkWorkoutLines.MAX_SWEAT_LOSS_ML + 1}"))
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 56 - - - lots"))
    }

    @Test fun `a header that cannot be a workout is refused`() {
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000000000 56 - - -"))
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000060000 1700000000000 56 - - -"))
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 ${t + WearLinkWorkoutLines.MAX_DURATION_MILLIS + 1} 56 - - -"))
        assertNull(WearLinkWorkoutLines.parseHeader("WO 0 60000 56 - - -"))
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 56 -1 - -"))
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 56 ${WearLinkWorkoutLines.MAX_STEPS + 1} - -"))
        assertNull(WearLinkWorkoutLines.parseHeader("WO 1700000000000 1700000060000 56 - - "))
        assertNull(WearLinkWorkoutLines.parseHeader("HV 1700000000000 1700000060000 56 - - -"))
    }

    @Test fun `a pause round-trips and an empty one is refused`() {
        val pause = WearLinkWorkout.Pause(t, t + 5_000)
        assertEquals(pause, WearLinkWorkoutLines.parsePause(WearLinkWorkoutLines.formatPause(pause)))
        assertNull(WearLinkWorkoutLines.parsePause("WP 1700000005000 1700000000000"))
        assertNull(WearLinkWorkoutLines.parsePause("WP 1700000000000"))
    }

    @Test fun `a route point round-trips, signed altitude and missing accuracy included`() {
        val point = WearLinkWorkout.RoutePoint(t, -337_000_000, 1_512_000_000, -42, null)
        assertEquals("WR 1700000000000 -337000000 1512000000 -42 -", WearLinkWorkoutLines.formatPoint(point))
        assertEquals(point, WearLinkWorkoutLines.parsePoint(WearLinkWorkoutLines.formatPoint(point)))
    }

    @Test fun `a point off the globe or without a time is refused`() {
        assertNull(WearLinkWorkoutLines.parsePoint("WR 1700000000000 900000001 0 - -"))
        assertNull(WearLinkWorkoutLines.parsePoint("WR 1700000000000 0 1800000001 - -"))
        assertNull(WearLinkWorkoutLines.parsePoint("WR 0 0 0 - -"))
        assertNull(WearLinkWorkoutLines.parsePoint("WR 1700000000000 0 0 - -5"))
        assertNull(WearLinkWorkoutLines.parsePoint("WR 1700000000000 0 0 -"))
    }

    @Test fun `every line of the longest point fits the line limit`() {
        val point = WearLinkWorkout.RoutePoint(Long.MAX_VALUE, -900_000_000, -1_800_000_000, -100_000, 100_000)
        assertTrue(WearLinkWorkoutLines.formatPoint(point).length < WearLinkProtocol.MAX_LINE_LENGTH)
    }

    @Test fun `lines come header first, then pauses, then points, and stop at the caps`() {
        val route = List(WearLinkWorkoutLines.MAX_POINTS + 10) { WearLinkWorkout.RoutePoint(t + it, 0, 0, null, null) }
        val workout = WearLinkWorkout(t, t + 60_000, 8, null, 1, null, listOf(WearLinkWorkout.Pause(t + 1, t + 2)), route)

        val lines = WearLinkWorkoutLines.lines(workout).toList()

        assertTrue(lines[0].startsWith("WO "))
        assertTrue(lines[1].startsWith("WP "))
        assertTrue(lines[2].startsWith("WR "))
        assertEquals(2 + WearLinkWorkoutLines.MAX_POINTS, lines.size)
    }

    @Test fun `a pool length round-trips, and a nonsense one is refused`() {
        val length = WearLinkWorkout.Segment(t, t + 30_000, 81, 18)
        assertEquals("WL 1700000000000 1700000030000 81 18", WearLinkWorkoutLines.formatSegment(length))
        assertEquals(length, WearLinkWorkoutLines.parseSegment(WearLinkWorkoutLines.formatSegment(length)))
        assertNull(WearLinkWorkoutLines.parseSegment("WL 1700000000000 1700000000000 81 18"))
        assertNull(WearLinkWorkoutLines.parseSegment("WL 1700000000000 1700000030000 81 x"))
        assertNull(WearLinkWorkoutLines.parseSegment("WP 1700000000000 1700000030000"))
    }

    @Test fun `a length without a count keeps its time and stroke, and so does one past the cap`() {
        val uncounted = WearLinkWorkout.Segment(t, t + 30_000, 81, null)
        assertEquals("WL 1700000000000 1700000030000 81 -", WearLinkWorkoutLines.formatSegment(uncounted))
        assertEquals(uncounted, WearLinkWorkoutLines.parseSegment(WearLinkWorkoutLines.formatSegment(uncounted)))
        assertEquals(uncounted, WearLinkWorkoutLines.parseSegment("WL 1700000000000 1700000030000 81 ${WearLinkWorkoutLines.MAX_REPETITIONS + 1}"))
        assertEquals(uncounted, WearLinkWorkoutLines.parseSegment("WL 1700000000000 1700000030000 81 -1"))
    }

    @Test fun `lengths go last, and only to a phone that reads them`() {
        val workout = WearLinkWorkout(t, t + 60_000, 74, null, 50, null, segments = listOf(WearLinkWorkout.Segment(t, t + 30_000, 81, 18)))
        assertEquals("WL", WearLinkWorkoutLines.lines(workout, withSegments = true).last().substringBefore(' '))
        assertTrue(WearLinkWorkoutLines.lines(workout).none { it.startsWith("WL ") })
    }

    @org.junit.Test
    fun `a goal rides on the header, with or without a sweat loss`() {
        val base = WearLinkWorkout(1_000, 2_000_000, 56, 10, 5000, null)
        for (goal in listOf("time:1800", "zone:2!", "interval:60:60:8!", "plan:d2000:d3000p240-299:d2000!")) {
            val back = WearLinkWorkoutLines.parseHeader(WearLinkWorkoutLines.formatHeader(base.copy(goal = goal)))
            org.junit.Assert.assertEquals(goal, back?.goal)
            org.junit.Assert.assertNull(back?.sweatLossMl)
        }
        val both = WearLinkWorkoutLines.parseHeader(WearLinkWorkoutLines.formatHeader(base.copy(sweatLossMl = 300, goal = "time:60")))
        org.junit.Assert.assertEquals(300, both?.sweatLossMl)
        org.junit.Assert.assertNull(WearLinkWorkoutLines.parseHeader(WearLinkWorkoutLines.formatHeader(base))?.goal)
        org.junit.Assert.assertNull(WearLinkWorkoutLines.parseHeader("WO 1000 2000000 56 10 5000 - - BAD GOAL")?.goal)
    }
}
