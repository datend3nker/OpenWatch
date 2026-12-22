package tech.mmarca.openwatch.wearlink

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Command
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Control

class WearLinkStartProfileTest {

    private val full = WearLinkStartProfile(185, listOf(100, 120, 140, 160, 175), imperial = true)

    @Test
    fun `a start with a profile round-trips, with and without a goal`() {
        val noGoal = Control(Command.START, "ride-1", 8, profile = full)
        val line = WearLinkWorkoutControl.formatControl(noGoal)
        assertTrue(line.endsWith(" p185:100,120,140,160,175:i"))
        assertEquals(noGoal, WearLinkWorkoutControl.parseControl(line))

        val withGoal = Control(Command.START, "ride-1", 8, goal = "time:1800", profile = WearLinkStartProfile(null, listOf(100, 120, 140, 160), false))
        val goalLine = WearLinkWorkoutControl.formatControl(withGoal)
        assertTrue(goalLine.endsWith(" time:1800 p-:100,120,140,160:m"))
        assertEquals(withGoal, WearLinkWorkoutControl.parseControl(goalLine))

        val plan = Control(Command.START, "s", 8, goal = "plan:d2000:d3000p240-299", profile = WearLinkStartProfile(190, emptyList(), null))
        assertEquals(plan, WearLinkWorkoutControl.parseControl(WearLinkWorkoutControl.formatControl(plan)))
    }

    @Test
    fun `a start without a profile, or with an empty one, is the line it always was`() {
        val plain = WearLinkWorkoutControl.formatControl(Control(Command.START, "s", 8, goal = "time:600"))
        assertEquals(5, plain.split(' ').size)
        assertEquals(plain, WearLinkWorkoutControl.formatControl(Control(Command.START, "s", 8, goal = "time:600", profile = WearLinkStartProfile())))
        assertNull(WearLinkWorkoutControl.parseControl(plain)!!.profile)
        // A goal named like a profile's first letter is still a goal.
        assertEquals("pace:10000:3300", WearLinkWorkoutControl.parseControl("WO_CTL start czE 8 pace:10000:3300")!!.goal)
    }

    @Test
    fun `only parts in bound make a profile`() {
        assertNull(WearLinkStartProfile.of(null, emptyList(), null))
        assertEquals(WearLinkStartProfile(185, emptyList(), null), WearLinkStartProfile.of(185, listOf(100, 100), null))
        assertEquals(WearLinkStartProfile(null, emptyList(), true), WearLinkStartProfile.of(29, List(6) { 100 + it }, true))
        assertEquals(WearLinkStartProfile(250, listOf(30, 250), null), WearLinkStartProfile.of(250, listOf(30, 250), null))
        assertNull(WearLinkStartProfile.of(251, listOf(29), null))
    }

    @Test
    fun `a malformed profile makes the whole start malformed`() {
        val bad = listOf(
            "p:-:m", "p185", "p185:-", "p185:-:", "p185:-:x", "p185:-:mm", "p-:-:-", "p29:-:m", "p251:-:m", "p1850:-:m", "p18:-:m",
            "p185:100,100:m", "p185:120,100:m", "p185:100,:m", "p185:,100:m", "p185:100,120,140,160,175,190:m", "p185:29,100:m", "p185:100,251:m",
            "p185:100;120:m", "p185:-1:m", "P185:-:m", "p185:-:M", "p+185:-:m", "p185:-:m:", "p0185:-:m",
        )
        bad.forEach {
            assertNull("start with $it", WearLinkWorkoutControl.parseControl("WO_CTL start czE 8 $it"))
            assertNull("start with goal and $it", WearLinkWorkoutControl.parseControl("WO_CTL start czE 8 time:600 $it"))
        }
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL start czE 8 time:600 p185:-:m extra"))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL start czE 8 p185:-:m p185:-:m"))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL start czE 8 p185:-:m time:600"))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL stop czE 8 p185:-:m x"))
        assertNull(WearLinkWorkoutControl.parseControl("WO_CTL watch czE recording p185:-:m x"))
    }

    @Test
    fun `random lines never throw and anything read is in bound and writes back the same`() {
        val random = Random(54)
        val alphabet = "p-:,mi0123456789 abcxyz"
        repeat(20_000) {
            val field = (0 until random.nextInt(0, 30)).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
            val read = WearLinkStartProfile.parse(field)
            if (read != null) {
                assertEquals(field, read.format())
                assertFalse(read.isEmpty)
                read.maxHeartRateBpm?.let { assertTrue(it in 30..250) }
                assertTrue(read.zoneBoundsBpm.size <= 5 && read.zoneBoundsBpm.all { it in 30..250 })
                assertTrue(read.zoneBoundsBpm.zipWithNext().all { (a, b) -> a < b })
            }
            WearLinkWorkoutControl.parseControl("WO_CTL start czE 8 $field")
            WearLinkWorkoutControl.parseControl("WO_CTL start czE 8 time:600 $field")
        }
        // Valid profiles of every shape survive.
        repeat(2_000) {
            val count = random.nextInt(0, 6)
            val bounds = (0 until count).map { 30 + it * 40 + random.nextInt(0, 30) }
            val made = WearLinkStartProfile.of(random.nextInt(25, 260).takeIf { random.nextBoolean() }, bounds, listOf(null, true, false)[random.nextInt(3)])
            if (made != null) assertEquals(made, WearLinkStartProfile.parse(made.format()))
        }
        assertNotNull(WearLinkStartProfile.parse("p185:100,120,140,160,175:i"))
    }

    @Test
    fun `the capability has a token of its own`() {
        assertEquals("sp", WearLinkWorkoutControl.CAPABILITY_PROFILE)
        val others = setOf("wq", "wg", "gp", "lv", "nx")
        assertFalse(WearLinkWorkoutControl.CAPABILITY_PROFILE in others)
    }
}
