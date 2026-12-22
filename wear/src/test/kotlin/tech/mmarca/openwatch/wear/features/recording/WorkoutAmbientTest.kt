package tech.mmarca.openwatch.wear.features.recording

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.UnitSystem
import tech.mmarca.openwatch.wear.WatchSensors
import tech.mmarca.openwatch.wear.workout.WorkoutSnapshot
import tech.mmarca.openwatch.wearlink.WorkoutSport

class WorkoutAmbientTest {

    private val snapshot = WorkoutSnapshot(
        activeSeconds = 3_725, paused = false, distanceMetres = 8_400, speedMetresPerSecond = 2.4,
        averageSpeedMetresPerSecond = 2.3, steps = 9_100, cadenceStepsPerMinute = 168, ascentMetres = 120,
        floors = null, heartRateBpm = 141, averageHeartRateBpm = 136, maxHeartRateBpm = 158, waitingForFix = false,
    )

    @Test
    fun `the ambient layout dashes what changes by the second and keeps the rest`() {
        assertEquals(
            listOf(
                AmbientLine(R.string.workout_heart_rate_placeholder),
                AmbientLine(R.string.workout_distance_placeholder),
                AmbientLine(R.string.workout_steps, 9_100),
                AmbientLine(R.string.workout_ascent, 120),
            ),
            ambientLines(WorkoutSport.RUNNING, snapshot, UnitSystem.METRIC),
        )
    }

    @Test
    fun `the ambient layout's distance and height follow the unit system`() {
        assertEquals(
            listOf(
                AmbientLine(R.string.workout_heart_rate_placeholder),
                AmbientLine(R.string.workout_distance_placeholder_mi),
                AmbientLine(R.string.workout_steps, 9_100),
                AmbientLine(R.string.workout_ascent_ft, 394), // 120 m
            ),
            ambientLines(WorkoutSport.RUNNING, snapshot, UnitSystem.IMPERIAL),
        )
    }

    @Test
    fun `a value the workout does not have gets no ambient line`() {
        val indoors = snapshot.copy(distanceMetres = null, heartRateBpm = null, averageHeartRateBpm = null, ascentMetres = 0)
        assertEquals(emptyList<AmbientLine>(), ambientLines(WorkoutSport.STATIONARY_BIKE, indoors, UnitSystem.METRIC))
    }

    @Test
    fun `the ambient clock has no seconds`() {
        assertEquals("1:02", ambientClock(3_725))
        assertEquals("0:00", ambientClock(59))
    }

    @Test
    fun `a page is set as roomy as fits the room, and no closer setting is measured`() {
        val heights = mapOf(PageFit.ROOMY to 348, PageFit.TIGHT to 304, PageFit.COMPACT to 270)
        val asked = mutableListOf<PageFit>()
        val heightOf = { fit: PageFit -> heights.getValue(fit).also { asked += fit } }

        assertEquals(PageFit.ROOMY, firstThatFits(PageFit.entries, room = 348, heightOf))
        assertEquals(listOf(PageFit.ROOMY), asked)
        assertEquals(PageFit.TIGHT, firstThatFits(PageFit.entries, room = 347, heightOf))
        assertEquals(PageFit.COMPACT, firstThatFits(PageFit.entries, room = 303, heightOf))
    }

    @Test
    fun `a page that fits no setting takes the closest one, to scroll`() {
        assertEquals(PageFit.COMPACT, firstThatFits(PageFit.entries, room = 100) { 270 })
    }

    @Test
    fun `a workout opens with the controls left of the overview and only the pages it fills`() {
        assertEquals(
            listOf(WorkoutPage.CONTROLS, WorkoutPage.OVERVIEW, WorkoutPage.HEART, WorkoutPage.PACE),
            workoutPagesOf(workoutFieldsOf(WorkoutSport.RUNNING, gps = true, WatchSensors.ALL)),
        )
        assertEquals(listOf(WorkoutPage.CONTROLS, WorkoutPage.OVERVIEW, WorkoutPage.HEART), workoutPagesOf(setOf(WorkoutField.HEART_RATE)))
        assertEquals(listOf(WorkoutPage.CONTROLS, WorkoutPage.OVERVIEW), workoutPagesOf(emptySet()))
    }

    @Test
    fun `the goal page sits right after the overview and only with a goal or a plan`() {
        val fields = workoutFieldsOf(WorkoutSport.RUNNING, gps = true, WatchSensors.ALL)
        assertEquals(
            listOf(WorkoutPage.CONTROLS, WorkoutPage.OVERVIEW, WorkoutPage.GOAL, WorkoutPage.HEART, WorkoutPage.PACE),
            workoutPagesOf(fields, goalPage = true),
        )
        assertEquals(
            listOf(WorkoutPage.CONTROLS, WorkoutPage.OVERVIEW, WorkoutPage.HEART, WorkoutPage.PACE),
            workoutPagesOf(fields, goalPage = false),
        )
        assertEquals(listOf(WorkoutPage.CONTROLS, WorkoutPage.OVERVIEW, WorkoutPage.GOAL), workoutPagesOf(emptySet(), goalPage = true))
    }

    @Test
    fun `a stage key changes with the stage and with nothing else`() {
        val step = tech.mmarca.openwatch.wear.workout.WorkoutGoal.Steps.Step(false, 60)
        fun stage(index: Int, remaining: Int) =
            tech.mmarca.openwatch.wear.workout.GoalStageView.PlanStage(index, 3, step, remaining, null, null)
        assertEquals(stageKeyOf(stage(1, 50)), stageKeyOf(stage(1, 49)))
        assert(stageKeyOf(stage(1, 50)) != stageKeyOf(stage(2, 50)))
        assertEquals(null, stageKeyOf(null))
        assertEquals(null, stageKeyOf(tech.mmarca.openwatch.wear.workout.GoalStageView.Amount(tech.mmarca.openwatch.wear.workout.GoalStageView.Measure.TIME, 1, 2)))
    }
}
