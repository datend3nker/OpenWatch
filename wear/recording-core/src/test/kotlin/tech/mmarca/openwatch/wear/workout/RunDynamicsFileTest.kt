package tech.mmarca.openwatch.wear.workout

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.MotionSeries
import tech.mmarca.healthcalculations.insights.RunningDynamics

class RunDynamicsFileTest {

    private val start = 1_800_000_000_000L

    /** A wrist running one step every 0.4 s, arm swinging at half that, forearm upright-ish, at 50 Hz. */
    private fun vertical(t: Double): Double {
        val dt = t - Math.round(t / 0.4) * 0.4
        return -4.0 + if (abs(dt) < 0.15) 36.0 * (0.5 + 0.5 * cos(PI * dt / 0.15)) else 0.0
    }

    private fun lines(minutes: Int): List<String> = buildList {
        add("epochMillis,sensor,x,y,z")
        for (i in 0 until minutes * 60 * 50) {
            val t = i * 0.02
            val v = vertical(t)
            add("${start + i * 20},a,0.0,${v * 0.94},${v * 0.34}")
            add("${start + i * 20},g,${3 * cos(PI / 0.4 * t)},0.0,0.0")
        }
    }

    @Test
    fun `a run read a window at a time gives the minutes read at once`() {
        val minutes = 25
        val all = lines(minutes)
        val windowed = RunDynamicsFile.analyze(all.asSequence(), start, emptyList())

        val rows = all.drop(1).map { it.split(',') }
        fun series(tag: String) = rows.filter { it[1] == tag }.let { r ->
            MotionSeries(LongArray(r.size) { r[it][0].toLong() }, FloatArray(r.size) { r[it][2].toFloat() },
                FloatArray(r.size) { r[it][3].toFloat() }, FloatArray(r.size) { r[it][4].toFloat() })
        }
        val whole = RunningDynamics.analyze(series("a"), series("g"), start)

        assertEquals(whole.map { it.minuteStart.toEpochMilli() }, windowed.map { it.epochMillis })
        whole.zip(windowed).forEach { (w, l) ->
            assertEquals(w.steps, l.steps)
            assertEquals(w.cadenceSpm * 10, l.cadence10.toDouble(), 1.0)
            assertEquals(w.contactMs!! * 10, l.contact10!!.toDouble(), 5.0)
            assertEquals(start, l.workoutStartMillis)
        }
    }

    @Test
    fun `a malformed line is skipped and an empty file gives nothing`() {
        val some = lines(3).toMutableList().apply { add(10, "garbage"); add(20, "1,a,x,1,1") }
        assertTrue(RunDynamicsFile.analyze(some.asSequence(), start, emptyList()).isNotEmpty())
        assertTrue(RunDynamicsFile.analyze(sequenceOf("epochMillis,sensor,x,y,z"), start, emptyList()).isEmpty())
    }
}
