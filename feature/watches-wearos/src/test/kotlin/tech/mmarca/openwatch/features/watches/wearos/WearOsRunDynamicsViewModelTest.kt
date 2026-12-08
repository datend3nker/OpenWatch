package tech.mmarca.openwatch.features.watches.wearos

import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute

/** A watch's run dynamics grouped into runs for its panel. */
class WearOsRunDynamicsViewModelTest {

    private fun minute(at: Long, run: Long, steps: Int = 160, cadence10: Int = 1_600) = WearLinkDynamicsMinute(
        epochMillis = at, workoutStartMillis = run, steps = steps, cadence10 = cadence10, stepCv10 = 30,
        contact10 = null, flight10 = null, impact100 = 250, swing10 = null, tilt10 = null,
        impactAsymmetry10 = null, contactAsymmetry10 = null,
    )

    @Test
    fun `minutes are grouped by the run they belong to, the newest run first and each in time order`() {
        val runs = runsOf(listOf(minute(61_000, 1_000), minute(1_000, 1_000), minute(500_000, 400_000)))

        assertEquals(listOf(400_000L, 1_000L), runs.map { it.startMillis })
        assertEquals(listOf(1_000L, 61_000L), runs[1].minutes.map { it.epochMillis })
    }

    @Test
    fun `a run's cadence is the mean of its minutes weighted by their steps`() {
        val run = runsOf(listOf(minute(1_000, 1_000, steps = 100, cadence10 = 1_000), minute(61_000, 1_000, steps = 300, cadence10 = 2_000))).single()

        assertEquals(175f, run.cadence, 0.01f)
    }
}
