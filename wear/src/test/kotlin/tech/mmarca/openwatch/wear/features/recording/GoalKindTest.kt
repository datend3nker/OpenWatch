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
        assertTrue(GoalKind.DISTANCE !in GoalKind.offeredFor(indoor))
        assertTrue(GoalKind.PACE !in GoalKind.offeredFor(indoor))
        assertTrue(GoalKind.DISTANCE in GoalKind.offeredFor(outdoor))
    }
}
