package tech.mmarca.openwatch.wear.workout

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wear.MetricStore
import tech.mmarca.openwatch.wear.WearMetrics
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WorkoutSport

/** A workout's header on the watch's own store: a sweat loss filled in after the stop rewrites the one row. */
@RunWith(AndroidJUnit4::class)
class MetricStoreWorkoutRowsTest {

    private val metricStore = MetricStore(ApplicationProvider.getApplicationContext(), name = null)
    private val store = WorkoutStore(MetricStoreWorkoutRows(metricStore))
    private val start = 1_794_000_000_000L

    @After
    fun close() = metricStore.close()

    @Test
    fun `a sweat loss replaces the stored header instead of adding a second one, and counts as a change`() {
        val workout = WearLinkWorkout(start, start + 30 * 60_000L, WorkoutSport.RUNNING.exerciseType, 4200, null, null)
        assertTrue(store.finish(workout, start + 31 * 60_000L))
        val before = metricStore.updates(WearMetrics.WORKOUTS).value

        assertTrue(store.setSweatLoss(start, 640))

        assertEquals(listOf(workout.copy(sweatLossMl = 640)), store.workoutsSince(0, 10).items)
        assertEquals(before + 1, metricStore.updates(WearMetrics.WORKOUTS).value)
    }
}
