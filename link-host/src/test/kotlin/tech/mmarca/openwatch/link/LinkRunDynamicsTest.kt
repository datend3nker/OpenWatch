package tech.mmarca.openwatch.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.data.local.wearos.RunDynamicsMinuteEntity

class LinkRunDynamicsTest {

    private fun row(device: String, start: Long, minute: Long, contact10: Int? = 2_440) = RunDynamicsMinuteEntity(
        deviceId = device, minuteMillis = minute, workoutStartMillis = start, steps = 150,
        cadence10 = 1_495, stepCv10 = 31, contact10 = contact10, flight10 = 1_570, impact100 = 523,
        swing10 = 450, tilt10 = -120, impactAsymmetry10 = 42, contactAsymmetry10 = null,
    )

    @Test
    fun `rows become one run per device and start, oldest first, in the link's units`() {
        val runs = linkRunDynamics(
            listOf(row("w", 2_000, 2_060_000), row("w", 1_000, 1_000), row("w", 2_000, 2_000), row("x", 2_000, 2_000, contact10 = null)),
        )

        assertEquals(listOf(1_000L, 2_000L, 2_000L), runs.map { it.workoutStartMillis })
        val run = runs.first { it.deviceId == "w" && it.workoutStartMillis == 2_000L }
        assertEquals(listOf(2_000L, 2_060_000L), run.minutes.map { it.startMillis })
        val minute = run.minutes.first()
        assertEquals(149.5, minute.cadenceSpm, 1e-9)
        assertEquals(244.0, minute.contactMs!!, 1e-9)
        assertEquals(5.23, minute.impactG, 1e-9)
        assertEquals(-12.0, minute.forearmTiltDeg!!, 1e-9)
        assertNull(minute.contactAsymmetryPercent)
        assertNull(runs.first { it.deviceId == "x" }.minutes.single().contactMs)
    }

    @Test
    fun `a client is told of a run whose minutes grew, and of nothing when none did`() {
        val one = linkRunDynamics(listOf(row("w", 1_000, 1_000)))
        val more = linkRunDynamics(listOf(row("w", 1_000, 1_000), row("w", 1_000, 61_000), row("w", 500_000, 500_000)))

        assertNull(dynamicsWritten(more, more))
        val told = dynamicsWritten(one, more)!!
        assertEquals(setOf("ExerciseSession"), told.recordTypes)
        assertEquals(1_000L, told.fromMillis)
        assertEquals(560_000L, told.toMillis)
        assertEquals("w", told.deviceId)
    }
}
