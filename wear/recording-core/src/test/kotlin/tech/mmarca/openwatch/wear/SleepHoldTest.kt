package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

class SleepHoldTest {

    private val start = 1_800_000_000_000L
    private var next = 0

    private fun minute(
        movement: Float = 0f,
        bpm: Int? = 60,
        screen: Boolean = false,
        steps: Int = 0,
        worn: Boolean = true,
        daytime: Boolean = false,
        angle: Float? = null,
    ) = SleepHold.Minute(start + 60_000L * next++, movement, bpm, screen, steps, worn, daytime, angleChange = angle)

    /** Thirty minutes of the day at a pulse of 75 so the level is known. */
    private fun SleepHold.day(count: Int = 30) = repeat(count) { onMinute(minute(movement = 12f, bpm = 75)) }

    private fun SleepHold.falling(count: Int) = repeat(count) { index -> onMinute(minute(bpm = 70 - index)) }

    /** Readings kept before [start], [perMinute] to a minute, one minute per value, oldest first. */
    private fun kept(bpm: List<Int>, perMinute: Int = 1) = bpm.flatMapIndexed { index, value ->
        val minuteStart = start - 60_000L * (bpm.size - index)
        List(perMinute) { WearLinkProtocol.HeartRateSample(minuteStart + 60_000L / perMinute * it, value) }
    }

    @Test
    fun `ten quiet minutes with a falling heart rate start the hold`() {
        val hold = SleepHold()
        hold.day()

        hold.falling(9)
        assertFalse(hold.isHolding)
        hold.falling(1)
        assertTrue(hold.isHolding)
    }

    @Test
    fun `a pulse that sinks slowly over the night starts it once it is under the level`() {
        val hold = SleepHold()
        // In bed, still: the pulse sinks half a beat every ten minutes from 66, as on 2026-11-27.
        repeat(30) { hold.onMinute(minute(movement = 12f, bpm = 66)) }
        repeat(180) { hold.onMinute(minute(bpm = 66)) }
        var minutes = 0
        while (!hold.isHolding && minutes < 180) {
            hold.onMinute(minute(bpm = 66 - minutes / 20))
            minutes++
        }

        assertTrue("started after $minutes minutes", hold.isHolding)
        assertTrue("not before the pulse is 4 under the level: $minutes", minutes >= 80)
    }

    @Test
    fun `sitting still at a steady heart rate never starts it`() {
        val hold = SleepHold()
        hold.day()

        repeat(120) { hold.onMinute(minute(bpm = 74 + it % 2)) }

        assertFalse(hold.isHolding)
    }

    @Test
    fun `a fall that stays near the waking level does not start it`() {
        val hold = SleepHold()
        hold.day()

        repeat(20) { hold.onMinute(minute(bpm = 75 - minOf(it, 3))) }

        assertFalse(hold.isHolding)
    }

    @Test
    fun `a minute with steps, the screen or movement breaks the quiet`() {
        // Each breaker is made where it falls, after the six quiet minutes: a minute stamped before them would be a late one.
        val breakers = listOf({ minute(steps = 3, bpm = 60) }, { minute(screen = true, bpm = 60) }, { minute(movement = 5f, bpm = 60) })
        for (breaker in breakers) {
            val hold = SleepHold()
            hold.day()
            hold.falling(6)
            hold.onMinute(breaker())
            hold.falling(6)
            assertFalse(hold.isHolding)
        }
    }

    @Test
    fun `without a known waking level it does not start`() {
        val hold = SleepHold()

        hold.day(5)
        hold.falling(12)

        assertFalse(hold.isHolding)
    }

    @Test
    fun `a turn in bed keeps the hold and five waking minutes release it`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(12)
        assertTrue(hold.isHolding)

        repeat(2) { hold.onMinute(minute(movement = 14f, bpm = 62)) }
        hold.onMinute(minute(bpm = 58))
        assertTrue(hold.isHolding)

        repeat(4) { hold.onMinute(minute(screen = true, bpm = 80)) }
        assertTrue(hold.isHolding)
        hold.onMinute(minute(steps = 20, bpm = 85))
        assertFalse(hold.isHolding)
    }

    @Test
    fun `the watch leaving the wrist releases the hold and the evidence starts again`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(12)

        hold.onMinute(minute(worn = false))
        assertFalse(hold.isHolding)

        hold.falling(9)
        assertFalse(hold.isHolding)
    }

    @Test
    fun `the cap releases the hold and a cooldown keeps it from starting again at once`() {
        val config = SleepHold.Config(maxHoldMinutes = 60, cooldownMinutes = 30)
        val hold = SleepHold(config)
        hold.day()
        hold.falling(12)
        assertTrue(hold.isHolding)

        repeat(60) { hold.onMinute(minute(bpm = 55)) }
        assertFalse(hold.isHolding)

        // A steady fall would start a hold, but not before the cooldown is over.
        repeat(25) { hold.onMinute(minute(bpm = 70 - it)) }
        assertFalse(hold.isHolding)
        repeat(15) { hold.onMinute(minute(bpm = 45 - it)) }
        assertTrue(hold.isHolding)
    }

    @Test
    fun `a gap in the minutes drops the evidence`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(6)
        next += 5
        hold.falling(4)

        assertEquals(false, hold.isHolding)
    }

    @Test
    fun `minutes that closed without a pulse start it once their late heart rate comes`() {
        val hold = SleepHold()
        hold.day()
        // The Samsung platform's pulse is minutes late with the screen off: the minutes close without it.
        val closed = List(10) { minute(bpm = null) }
        closed.forEach { hold.onMinute(it) }
        assertFalse(hold.isHolding)

        closed.forEachIndexed { index, it -> hold.onMinute(it.copy(bpm = 70 - index)) }

        assertTrue(hold.isHolding)
    }

    @Test
    fun `a minute that comes late fills its gap`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(4)
        val missing = minute(bpm = 66)
        repeat(5) { index -> hold.onMinute(minute(bpm = 65 - index)) }
        assertFalse(hold.isHolding)

        hold.onMinute(missing)

        assertTrue(hold.isHolding)
    }

    @Test
    fun `a minute seen again does not count twice toward a running hold`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(10)
        assertTrue(hold.isHolding)
        val waking = List(4) { minute(screen = true) }
        waking.forEach { hold.onMinute(it) }

        // The same four waking minutes again, with their late pulse: still four of the five that release it.
        waking.forEach { hold.onMinute(it.copy(bpm = 58)) }

        assertTrue(hold.isHolding)
    }

    @Test
    fun `a hold started at night knows where its quiet run began, until it ends`() {
        val hold = SleepHold()
        hold.day()
        val runStart = start + 60_000L * next

        hold.falling(10)

        assertTrue(hold.isHolding)
        assertEquals(runStart, hold.nightQuietRunStart)
        repeat(5) { hold.onMinute(minute(screen = true)) }
        assertFalse(hold.isHolding)
        assertEquals(null, hold.nightQuietRunStart)
    }

    @Test
    fun `a hold started by day has no quiet run to reach back to`() {
        val hold = SleepHold()
        hold.day()

        repeat(20) { index -> hold.onMinute(minute(bpm = 70 - index / 2, daytime = true)) }

        assertTrue(hold.isHolding)
        assertEquals(null, hold.nightQuietRunStart)
    }

    @Test
    fun `by day the quiet run must be twenty minutes`() {
        val hold = SleepHold()
        hold.day()

        repeat(19) { index -> hold.onMinute(minute(bpm = 70 - index / 2, daytime = true)) }
        assertFalse(hold.isHolding)
        hold.onMinute(minute(bpm = 60, daytime = true))
        assertTrue(hold.isHolding)
    }

    @Test
    fun `using the phone is one waking minute, not the end of the hold`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(12)
        assertTrue(hold.isHolding)

        hold.onPhoneActive(start + 60_000L * next + 30_000L)
        hold.onMinute(minute(bpm = 58))
        hold.onMinute(minute(screen = true, bpm = 58))
        hold.onMinute(minute(bpm = 58))

        assertTrue(hold.isHolding)
    }

    @Test
    fun `phone use counts toward the waking minutes that release the hold`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(12)

        hold.onPhoneActive(start + 60_000L * next)
        hold.onMinute(minute(bpm = 58))
        repeat(4) { hold.onMinute(minute(screen = true, bpm = 58)) }

        assertFalse(hold.isHolding)
    }

    @Test
    fun `using the phone keeps no hold from starting once the wearer is quiet again`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(5)
        hold.onPhoneActive(start + 60_000L * next)
        hold.onMinute(minute(bpm = 66))
        assertFalse(hold.isHolding)

        hold.falling(10)
        assertTrue(hold.isHolding)
    }

    @Test
    fun `a glance at the watch does not end the hold`() {
        val hold = SleepHold()
        hold.day()
        hold.falling(12)

        hold.onMinute(minute(screen = true, bpm = 58))
        hold.onMinute(minute(bpm = 58))

        assertTrue(hold.isHolding)
    }

    @Test
    fun `a seeded level starts the hold without fresh day readings first`() {
        val hold = SleepHold()
        hold.seedLevel(kept(List(60) { 75 }))

        hold.falling(10)

        assertTrue(hold.isHolding)
    }

    @Test
    fun `fewer seeded readings than the day needs do not start it`() {
        val hold = SleepHold()
        hold.seedLevel(emptyList())

        // The ten falling minutes are themselves counted toward the level while not yet holding,
        // so they alone (ten) still fall short of minLevelReadings (twenty).
        hold.falling(10)

        assertFalse(hold.isHolding)
    }

    @Test
    fun `seeded readings count once a minute, as the level is fed live`() {
        val hold = SleepHold()
        // Five minutes at the full ten-second rate: thirty readings, but five of the level's values.
        // With the ten falling minutes that is fifteen, short of minLevelReadings (twenty); counted
        // one by one, the thirty readings alone would have passed it.
        hold.seedLevel(kept(List(5) { 75 }, perMinute = 6))

        hold.falling(10)

        assertFalse(hold.isHolding)
    }

    @Test
    fun `seeding only takes the newest readings, up to the level's own size`() {
        val hold = SleepHold()
        // 200 low readings (an old, already-sleeping level), then 100 at the real waking level: the
        // median of the kept window (levelReadings, 180) is dominated by the newer, higher ones.
        hold.seedLevel(kept(List(200) { 50 } + List(100) { 75 }))

        hold.falling(10)

        assertTrue(hold.isHolding)
    }

    @Test
    fun `a reading already seen through onMinute is never overwritten by seeding`() {
        val hold = SleepHold()
        hold.day()

        hold.seedLevel(kept(List(60) { 50 }))
        hold.falling(10)

        // The real day() level (75) decides, not the seed's lower one: still starts as day() alone would.
        assertTrue(hold.isHolding)
    }

    @Test
    fun `a wrist that keeps turning at a desk does not start the hold, however low the pulse`() {
        // As the author's watch saw a night at the computer: still, pulse down, the angle changing 2 to 5 degrees.
        val hold = SleepHold()
        hold.day()
        repeat(15) { hold.onMinute(minute(bpm = 56, angle = 3f)) }
        assertFalse(hold.isHolding)
    }

    @Test
    fun `an arm that keeps its angle, or one whose angle is unknown, starts it`() {
        val still = SleepHold()
        still.day()
        repeat(10) { still.onMinute(minute(bpm = 60, angle = if (it == 4) 6f else 0.3f)) }
        assertTrue("one turn in the run does not hold it back", still.isHolding)

        val unknown = SleepHold()
        unknown.day()
        repeat(10) { unknown.onMinute(minute(bpm = 60)) }
        assertTrue(unknown.isHolding)
    }
    @Test
    fun `lying still before sleep does not pull the level down to the sleeper's pulse`() {
        val hold = SleepHold()
        hold.day()
        // Still, just above the line for hours, then asleep: the level stays the awake one.
        repeat(200) { hold.onMinute(minute(bpm = 72)) }
        assertFalse(hold.isHolding)

        repeat(10) { hold.onMinute(minute(bpm = 70)) }

        assertTrue(hold.isHolding)
    }
}
