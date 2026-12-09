package tech.mmarca.openwatch.wear.features.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wear.workout.WorkoutGoal
import tech.mmarca.openwatch.wearlink.WorkoutSport

class GoalKindTest {
    @Test
    fun everyKindRoundTripsItsDefault() {
        for (kind in GoalKind.entries) {
            val values = kind.valuesOf(kind.default)!!
            assertEquals(kind.fields.size, values.size)
            assertEquals(kind.default, kind.goalOf(values))
            assertEquals(kind, GoalKind.of(kind.default))
            assertTrue(values.indices.all { values[it] in kind.fields[it].min..kind.fields[it].max })
        }
    }

    @Test
    fun openHasNoKind() {
        assertNull(GoalKind.of(WorkoutGoal.Open))
    }

    @Test
    fun distanceKindsNeedAGpsSport() {
        val indoor = WorkoutSport.entries.first { !it.gps }
        val outdoor = WorkoutSport.entries.first { it.gps }
        val measures = GoalMeasures(route = true, weight = true, zones = true)
        assertTrue(GoalKind.DISTANCE !in GoalKind.offeredFor(indoor, measures))
        assertTrue(GoalKind.PACE !in GoalKind.offeredFor(indoor, measures))
        assertTrue(GoalKind.DISTANCE in GoalKind.offeredFor(outdoor, measures))
    }

    @Test
    fun aKindIsOfferedOnlyWhereTheWatchMeasuresIt() {
        val outdoor = WorkoutSport.entries.first { it.gps }
        val none = GoalMeasures(route = false, weight = false, zones = false)
        val offered = GoalKind.offeredFor(outdoor, none)
        assertTrue(GoalKind.DISTANCE !in offered && GoalKind.PACE !in offered)
        assertTrue(GoalKind.CALORIES !in offered && GoalKind.ZONE !in offered)
        assertTrue(GoalKind.TIME in offered && GoalKind.INTERVAL in offered)
    }
}
