package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutSportTest {
    @Test fun `ids and exercise types are unique`() {
        assertEquals(WorkoutSport.entries.size, WorkoutSport.entries.map { it.id }.toSet().size)
        assertEquals(WorkoutSport.entries.size, WorkoutSport.entries.map { it.exerciseType }.toSet().size)
    }

    @Test fun `the ski sports are Health Connect skiing and snowboarding, with a route, saving the GPS and no auto-pause`() {
        assertEquals(61, WorkoutSport.DOWNHILL_SKIING.exerciseType)
        assertEquals(62, WorkoutSport.SNOWBOARDING.exerciseType)
        for (sport in listOf(WorkoutSport.DOWNHILL_SKIING, WorkoutSport.SNOWBOARDING)) {
            assertTrue(sport.gps && sport.savesGps && sport.elevation)
            assertFalse(sport.autoPause)
        }
        assertTrue(WorkoutSport.RUNNING.autoPause)
        assertFalse(WorkoutSport.TREADMILL.autoPause)
    }
}
