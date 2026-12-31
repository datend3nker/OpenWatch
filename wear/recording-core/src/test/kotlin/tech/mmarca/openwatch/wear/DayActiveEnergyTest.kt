package tech.mmarca.openwatch.wear

import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.wearlink.DaySummary

class DayActiveEnergyTest {

    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 11, 2)

    private fun at(day: LocalDate, hour: Int, minute: Int = 0) = day.atTime(hour, minute).toInstant(zone).toEpochMilli()

    private val run = EnergySpan(at(today, 10) + 250, at(today, 11), 400.0)
    private val ride = EnergySpan(at(today, 15), at(today, 16), 250.0)

    private fun phone(total: Int?, vararg included: EnergySpan) =
        DaySummary(today.toEpochDay(), activeKcal = total, includedWorkouts = included.map { it.startMillis / 1000 })

    private fun of(phone: DaySummary?, vararg workouts: EnergySpan, date: LocalDate = today) =
        DayActiveEnergy.of(date, zone, phone, workouts.toList())

    @Test
    fun `a workout is added until the phone's total holds it, and then counts once`() {
        assertEquals(500, of(phone(100), run))
        // The sync: the phone's figure, with its own estimate of the run, replaces the watch's.
        assertEquals(480, of(phone(480, run), run))
        assertEquals(730, of(phone(480, run), run, ride))
        assertEquals(720, of(phone(720, run, ride), run, ride))
    }

    @Test
    fun `without a phone total the watch's workouts stand, named or not`() {
        assertEquals(650, of(null, run, ride))
        assertEquals(400, of(phone(null, run), run))
        assertNull(of(null))
        assertNull(of(phone(null)))
    }

    @Test
    fun `a total from a phone that names no workouts stands alone`() {
        assertEquals(480, of(DaySummary(today.toEpochDay(), activeKcal = 480), run))
    }

    @Test
    fun `a workout across midnight is shared by its time on each day`() {
        val yesterday = today.minusDays(1)
        val late = EnergySpan(at(yesterday, 23, 30), at(today, 0, 30), 300.0)
        assertEquals(150, of(null, late, date = yesterday))
        assertEquals(150, of(null, late))
        assertNull(of(null, late, date = today.plusDays(1)))
    }

    @Test
    fun `walking after the phone's newest minute is added, and none where the total names no walking`() {
        val walk = EnergySpan(at(today, 12), at(today, 12, 1), 5.0)
        val later = EnergySpan(at(today, 13), at(today, 13, 1), 7.0)
        fun walked(total: Int?, until: Long?) = DayActiveEnergy.of(
            today, zone, phone(total).copy(walkedUntil = until), emptyList(), listOf(walk, later),
        )

        assertEquals(107, walked(100, walk.startMillis / 1000))
        assertEquals(112, walked(112, later.startMillis / 1000))
        assertEquals(100, walked(100, 0))
        assertEquals(100, walked(100, null))
        assertEquals(12, walked(null, 0))
    }
}
