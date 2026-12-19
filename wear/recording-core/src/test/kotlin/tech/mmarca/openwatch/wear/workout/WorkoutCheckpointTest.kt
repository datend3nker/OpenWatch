package tech.mmarca.openwatch.wear.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkWorkout

class WorkoutCheckpointTest {

    @Test fun `a bare checkpoint round-trips`() {
        val bare = WorkoutCheckpoint("70", 1_700_000_000_000, 1_700_000_015_000, false, null, null, null, emptyList(), null)

        assertEquals("v1 70 1700000000000 1700000015000 0 - - - - -", bare.encode())
        assertEquals(bare, WorkoutCheckpoint.decode(bare.encode()))
    }

    @Test fun `a full checkpoint round-trips`() {
        val full = WorkoutCheckpoint(
            "56", 1_700_000_000_000, 1_700_000_900_000, true, 3210, 4000, 420,
            listOf(WearLinkWorkout.Pause(1_700_000_100_000, 1_700_000_160_000), WearLinkWorkout.Pause(1_700_000_300_000, 1_700_000_330_000)),
            1_700_000_800_000,
        )

        assertEquals(full, WorkoutCheckpoint.decode(full.encode()))
    }

    @Test fun `a goal rides at the end, and a checkpoint without one keeps its old shape`() {
        val bare = WorkoutCheckpoint("56", 1_700_000_000_000, 1_700_000_015_000, true, 800, null, null, emptyList(), null)
        val withGoal = bare.copy(goal = "pace:5000:1500!")

        assertEquals("v1 56 1700000000000 1700000015000 1 800 - - - - pace:5000:1500!", withGoal.encode())
        assertEquals(withGoal, WorkoutCheckpoint.decode(withGoal.encode()))
        assertEquals(bare, WorkoutCheckpoint.decode(bare.encode() + " NOT-A-GOAL"))
    }

    @Test fun `text this build cannot read gives none`() {
        assertNull(WorkoutCheckpoint.decode(null))
        assertNull(WorkoutCheckpoint.decode(""))
        assertNull(WorkoutCheckpoint.decode("v2 70 1 2 0 - - - - -"))
        assertNull(WorkoutCheckpoint.decode("v1 70 x 2 0 - - - - -"))
        assertNull(WorkoutCheckpoint.decode("v1 70 1 2 0 - - - - 5"))
        assertNull(WorkoutCheckpoint.decode("v1 70 1 2 0"))
    }

    @Test fun `a workout without GPS round-trips as 0 and the old lines still parse`() {
        val off = WorkoutCheckpoint("61", 1_700_000_000_000, 1_700_000_015_000, false, null, null, 120, emptyList(), null)

        assertEquals("v1 61 1700000000000 1700000015000 0 - - 120 - -", off.encode())
        assertEquals(off, WorkoutCheckpoint.decode(off.encode()))
        assertEquals(false, WorkoutCheckpoint.decode("v1 56 1700000000000 1700000015000 0 - - - - -")!!.useGps)
    }

    @Test fun `the saver round-trips and an older line parses with it off`() {
        val saver = WorkoutCheckpoint("61", 1_700_000_000_000, 1_700_000_015_000, true, 800, null, 120, emptyList(), null, gpsSaver = true)

        assertEquals("v1 61 1700000000000 1700000015000 s 800 - 120 - -", saver.encode())
        assertEquals(saver, WorkoutCheckpoint.decode(saver.encode()))
        val old = WorkoutCheckpoint.decode("v1 56 1700000000000 1700000015000 1 800 - - - -")!!
        assertEquals(true, old.useGps)
        assertEquals(false, old.gpsSaver)
    }
}
