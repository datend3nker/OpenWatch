package tech.mmarca.openwatch.wear

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.IntensityWorkoutInput
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WorkoutMetrics
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WearLinkProtocol.MinuteKind
import tech.mmarca.openwatch.wearlink.WearLinkProtocol.SleepMinute

class MoveReminderTest {

    private val zone = ZoneOffset.UTC

    private val preferences = WatchPreferences(
        heartRateDay = HeartRateInterval.EVERY_10_SECONDS,
        heartRateSource = MeasurementSource.RAW_SENSOR,
        hrvSource = MeasurementSource.RAW_SENSOR,
        syncedSleepHold = false,
        skinTemperature = false,
        spo2AtNight = false,
    )

    /** 10:00 on a weekday: by day. */
    private val start = LocalDateTime.of(2026, 12, 7, 10, 0).toEpochSecond(zone) * 1000

    private fun minute(index: Int, flags: Int = 0) = SleepMinute(
        epochMillis = start + index * 60_000L,
        kind = MinuteKind.RAW,
        offsetSeconds = 0,
        flags = flags,
        sampleCount = 300,
        movement10 = 0,
        bpm = 70,
        heartRateSd10 = 10,
        heartRateSamples = 6,
        meanMilliG = intArrayOf(0, 0, 1000),
        sdMilliG = intArrayOf(1, 1, 1),
        zAngleMin = 80,
        zAngleMax = 80,
        zAngleDelta10 = 0,
    )

    /** [count] minutes of sitting, and the row of the minute after them, which the window waits for. */
    private fun sitting(count: Int = MoveReminder.SITTING_MINUTES) = (0..count).map { minute(it) }

    /** Just after the minute after the [count]th was stored, some 90 s after it began. */
    private fun nowAfter(count: Int) = start + count * 60_000L + 90_000L

    private fun steps(index: Int, steps: Int) = WearLinkProtocol.StepMinute(start + index * 60_000L, steps)

    @Test
    fun `fifty worn minutes without walking by day are due a reminder, forty-nine are not`() {
        assertTrue(MoveReminder.due(sitting(), emptyList(), nowAfter(50), 0, zone))
        assertFalse(MoveReminder.due(sitting(49), emptyList(), nowAfter(49), 0, zone))
    }

    @Test
    fun `a few steps to the printer do not count as moving, a minute of walking does`() {
        assertTrue(MoveReminder.due(sitting(), listOf(steps(20, 12)), nowAfter(50), 0, zone))
        assertFalse(MoveReminder.due(sitting(), listOf(steps(20, 80)), nowAfter(50), 0, zone))
    }

    @Test
    fun `a walk after the last closed minute, or split across two minutes, starts the count again`() {
        assertFalse(MoveReminder.due(sitting(), listOf(steps(50, 90)), nowAfter(50), 0, zone))
        assertFalse(MoveReminder.due(sitting(), listOf(steps(20, 22), steps(21, 22)), nowAfter(50), 0, zone))
        assertTrue(MoveReminder.due(sitting(), listOf(steps(20, 22), steps(30, 22)), nowAfter(50), 0, zone))
    }

    @Test
    fun `a minute off the wrist, on the charger or without its row is no proof of sitting`() {
        val off = sitting().toMutableList().also { it[10] = minute(10, WearLinkProtocol.FLAG_OFF_BODY) }
        assertFalse(MoveReminder.due(off, emptyList(), nowAfter(50), 0, zone))
        val charging = sitting().toMutableList().also { it[10] = minute(10, WearLinkProtocol.FLAG_CHARGING) }
        assertFalse(MoveReminder.due(charging, emptyList(), nowAfter(50), 0, zone))
        assertFalse(MoveReminder.due(sitting().filterNot { it.epochMillis == start + 600_000L }, emptyList(), nowAfter(50), 0, zone))
    }

    @Test
    fun `nothing is known when the newest row is old`() {
        assertFalse(MoveReminder.due(sitting(), emptyList(), nowAfter(50) + MoveReminder.FRESH_MILLIS, 0, zone))
    }

    @Test
    fun `one reminder per fifty minutes of sitting`() {
        val reminded = nowAfter(50)
        assertFalse(MoveReminder.due(sitting(51), emptyList(), nowAfter(51), reminded, zone))
        assertTrue(MoveReminder.due(sitting(101), emptyList(), nowAfter(101), reminded, zone))
    }

    @Test
    fun `not in the evening or at night, nor for a run that began before the day did`() {
        val evening = LocalDateTime.of(2026, 12, 7, 21, 0).toEpochSecond(zone) * 1000
        val rows = (0..50).map { minute(it).copy(epochMillis = evening + it * 60_000L) }
        assertFalse(MoveReminder.due(rows, emptyList(), evening + 50 * 60_000L + 90_000L, 0, zone))
        // Asleep from 7:30 without a hold: the minutes before 8:00 are no sitting by day.
        val morning = LocalDateTime.of(2026, 12, 7, 7, 30).toEpochSecond(zone) * 1000
        val waking = (0..50).map { minute(it).copy(epochMillis = morning + it * 60_000L) }
        assertFalse(MoveReminder.due(waking, emptyList(), morning + 50 * 60_000L + 90_000L, 0, zone))
    }

    @Test
    fun `only in the wearer's hours and on their weekdays`() {
        fun due(hours: MoveHours) = MoveReminder.due(sitting(), emptyList(), nowAfter(50), 0, zone, hours)
        // The start is Monday 10:00.
        assertTrue(due(MoveHours(startHour = 10, endHour = 11, days = setOf(DayOfWeek.MONDAY))))
        assertFalse(due(MoveHours(startHour = 11, endHour = 17)))
        assertFalse(due(MoveHours(startHour = 7, endHour = 10)))
        assertFalse(due(MoveHours(days = setOf(DayOfWeek.TUESDAY))))
        assertFalse(due(MoveHours(days = emptySet())))
    }

    @Test
    fun `the hours step round without crossing`() {
        val hours = MoveHours(startHour = 8, endHour = 9)
        assertEquals(0, hours.stepStart(1).startHour)
        assertEquals(10, hours.stepEnd(1).endHour)
        assertEquals(24, hours.stepEnd(-1).endHour)
        assertEquals(9, MoveHours(8, 24).stepEnd(1).endHour)
    }

    @Test
    fun `after a training day's cardio it takes twice the sitting`() {
        assertEquals(50, MoveReminder.sittingMinutes(MoveReminder.ACTIVE_DAY_MINUTES - 1))
        assertEquals(100, MoveReminder.sittingMinutes(MoveReminder.ACTIVE_DAY_MINUTES))
        assertFalse(MoveReminder.due(sitting(), emptyList(), nowAfter(50), 0, zone, sittingMinutes = 100))
        assertTrue(MoveReminder.due(sitting(100), emptyList(), nowAfter(100), 0, zone, sittingMinutes = 100))
    }

    @Test
    fun `cardio minutes come from the heart rate only with an age or a maximum, and from workouts`() {
        val day = LocalDate.of(2026, 12, 7)
        // 20 minutes at 140 bpm, resting 60, maximum 180: vigorous, which counts double.
        val beats = (0..120).map { WorkoutMetrics.Beat(start + it * 10_000L, 140) }
        val known = preferences.copy(maxHeartRate = 180, restingHeartRate = 60)
        assertEquals(40, MoveCardio.dayMinutes(day, beats, emptyList(), known))
        assertEquals(0, MoveCardio.dayMinutes(day, beats, emptyList(), preferences))
        val run = IntensityWorkoutInput(durationMinutes = 30.0, activeCaloriesKcal = 300.0)
        assertEquals(60, MoveCardio.dayMinutes(day, beats, listOf(run), preferences))
    }

    @Test
    fun `the week runs from Monday and lacks what is short of the goal`() {
        assertEquals(LocalDate.of(2026, 12, 7), MoveCardio.weekStart(LocalDate.of(2026, 12, 13)))
        assertEquals(LocalDate.of(2026, 12, 7), MoveCardio.weekStart(LocalDate.of(2026, 12, 7)))
        assertEquals(150, MoveCardio.missingMinutes(0))
        assertEquals(0, MoveCardio.missingMinutes(200))
    }

    @Test
    fun `a pause for today ends at the next local midnight`() {
        val evening = LocalDateTime.of(2026, 12, 7, 22, 30).toEpochSecond(zone) * 1000
        val midnight = LocalDateTime.of(2026, 12, 8, 0, 0).toEpochSecond(zone) * 1000

        assertEquals(midnight, MoveReminder.endOfDayMillis(start, zone))
        assertEquals(midnight, MoveReminder.endOfDayMillis(evening, zone))
        assertEquals(midnight + 24 * 3_600_000L, MoveReminder.endOfDayMillis(midnight, zone))
    }
}
