package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutSportTest {
    @Test fun `ids are unique, and only the cross-country sports share a type, with downhill skiing first`() {
        assertEquals(WorkoutSport.entries.size, WorkoutSport.entries.map { it.id }.toSet().size)
        val shared = WorkoutSport.entries.groupBy { it.exerciseType }.filterValues { it.size > 1 }
        assertEquals(setOf(61), shared.keys)
        assertEquals(listOf(WorkoutSport.DOWNHILL_SKIING, WorkoutSport.CROSS_COUNTRY_CLASSIC, WorkoutSport.CROSS_COUNTRY_SKATING), shared.getValue(61))
        assertEquals(WorkoutSport.DOWNHILL_SKIING, WorkoutSport.fromExerciseType(61))
    }

    @Test fun `the cross-country sports are skiing with a full route, auto-pause and no ski-day saving`() {
        for (sport in listOf(WorkoutSport.CROSS_COUNTRY_CLASSIC, WorkoutSport.CROSS_COUNTRY_SKATING)) {
            assertEquals(61, sport.exerciseType)
            assertTrue(sport.gps && sport.elevation && sport.distance && sport.crossCountry)
            assertFalse(sport.steps || sport.savesGps)
            assertTrue(sport.autoPause)
            assertEquals(sport.id, sport.headerId)
            assertEquals(sport, WorkoutSport.fromId(sport.id))
        }
        assertFalse(WorkoutSport.DOWNHILL_SKIING.crossCountry)
        assertEquals(null, WorkoutSport.DOWNHILL_SKIING.headerId)
        assertEquals(null, WorkoutSport.RUNNING.headerId)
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
