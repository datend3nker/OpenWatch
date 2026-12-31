package tech.mmarca.openwatch.wear

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import tech.mmarca.healthcalculations.insights.DefaultWeeklyIntensityMinutesTarget
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * When the move reminder may come, as the wearer set it: from [startHour] o'clock to [endHour] o'clock
 * (24 is midnight), on [days]. The default is every day from 8 to 21.
 */
data class MoveHours(
    val startHour: Int = DEFAULT_START_HOUR,
    val endHour: Int = DEFAULT_END_HOUR,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
) {
    /** Whether a stretch of one day, from the minute [from] to the minute [until], lies in these hours. */
    fun covers(from: ZonedDateTime, until: ZonedDateTime): Boolean =
        from.dayOfWeek in days && from.hour >= startHour && until.hour < endHour

    /** The hours with the start an hour on ([step] 1) or back (-1), round again before the end. */
    fun stepStart(step: Int): MoveHours = copy(startHour = Math.floorMod(startHour + step, endHour))

    /** The hours with the end an hour on or back, round again between the start and midnight. */
    fun stepEnd(step: Int): MoveHours = copy(endHour = startHour + 1 + Math.floorMod(endHour - startHour - 1 + step, 24 - startHour))

    /** The hours with [day] added or taken out. */
    fun toggle(day: DayOfWeek): MoveHours = copy(days = if (day in days) days - day else days + day)

    companion object {
        const val DEFAULT_START_HOUR = 8
        const val DEFAULT_END_HOUR = 21
    }
}

/**
 * Whether the wearer has sat long enough to be reminded to move: the last [SITTING_MINUTES] closed
 * minutes (or [RELAXED_SITTING_MINUTES], see [sittingMinutes]) each have a minute row of the watch ([WearLinkProtocol.SleepMinute]) that was worn and off
 * the charger, and fewer than [ACTIVE_STEPS] steps; all of them lie in the wearer's [MoveHours]
 * (local time, one day); and no reminder fell inside them, so a wearer who stays
 * seated is reminded again only after as long once more. The caller moves the last reminder's time
 * on while sleep is held or a workout runs, so neither counts as sitting.
 *
 * The window ends a minute before the newest row the watch stored, which must be under
 * [FRESH_MILLIS] old: a minute's row is stored some 90 s after it began and its steps a moment
 * later, so the window's minutes have both. A minute without its row is not
 * proof of sitting: the reminder waits. A few steps to the printer, under [ACTIVE_STEPS] a minute, do
 * not count as moving; a minute of walking does, and starts the count again.
 *
 * After [ACTIVE_DAY_MINUTES] intensity minutes on a day ([MoveCardio]) the sitting it takes doubles:
 * the wearer who has trained is still reminded, half as often.
 *
 * App heuristic: the fifty minutes and the default hours are those Samsung's own inactivity alert uses
 * on a Galaxy Watch; that alert's sensor is Samsung's alone. The reading is of rows the watch keeps
 * anyway, so it costs no sensor and no wake-up. Pure.
 */
object MoveReminder {

    const val SITTING_MINUTES = 50
    const val ACTIVE_STEPS = 30
    const val WALK_STEPS = 40
    const val RELAXED_SITTING_MINUTES = 2 * SITTING_MINUTES

    /** A fifth of the week's [DefaultWeeklyIntensityMinutesTarget]: a training day's share. */
    const val ACTIVE_DAY_MINUTES = DefaultWeeklyIntensityMinutesTarget / 5

    /** How long the wearer sits before a reminder, after [todayMinutes] intensity minutes today. */
    fun sittingMinutes(todayMinutes: Int): Int =
        if (todayMinutes >= ACTIVE_DAY_MINUTES) RELAXED_SITTING_MINUTES else SITTING_MINUTES

    private const val MINUTE_MILLIS = 60_000L

    /** The newest row is this recent at most: older, the watch stored nothing lately and nothing is known. */
    const val FRESH_MILLIS = 4 * 60_000L

    /** The first instant after the local day [nowMillis] falls in: a reminder the wearer paused for today waits until then. */
    fun endOfDayMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    /**
     * Whether the wearer got up between [from] and [until]: [ACTIVE_STEPS] in one minute, or [WALK_STEPS]
     * over two in a row, so a short walk split by the minute's edge counts.
     */
    private fun walked(stepsBy: Map<Long, Int>, from: Long, until: Long): Boolean = stepsBy.any { (minute, steps) ->
        minute in from..until && (steps >= ACTIVE_STEPS || steps + (stepsBy[minute - MINUTE_MILLIS] ?: 0) >= WALK_STEPS)
    }

    /** True when a reminder is due at [nowMillis]; [lastRemindedMillis] is the last one's time, 0 for none. */
    fun due(
        minutes: List<WearLinkProtocol.SleepMinute>,
        steps: List<WearLinkProtocol.StepMinute>,
        nowMillis: Long,
        lastRemindedMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        hours: MoveHours = MoveHours(),
        sittingMinutes: Int = SITTING_MINUTES,
    ): Boolean {
        val latest = minutes.maxOfOrNull { it.epochMillis }?.takeIf { it >= nowMillis - FRESH_MILLIS } ?: return false
        val newest = latest - MINUTE_MILLIS
        val first = newest - (sittingMinutes - 1) * MINUTE_MILLIS
        // A reminder comes after the run's minutes: the minute it falls in may start the next run.
        if (lastRemindedMillis >= first + MINUTE_MILLIS) return false
        val from = Instant.ofEpochMilli(first).atZone(zone)
        val until = Instant.ofEpochMilli(newest).atZone(zone)
        if (from.toLocalDate() != until.toLocalDate() || !hours.covers(from, until)) return false
        val rows = minutes.associateBy { it.epochMillis }
        val stepsBy = steps.groupBy { it.epochMillis - Math.floorMod(it.epochMillis, MINUTE_MILLIS) }
            .mapValues { (_, list) -> list.sumOf { it.steps } }
        // A walk after the window's last closed minute ends the sitting too: the minute rows run minutes behind.
        if (walked(stepsBy, first, nowMillis)) return false
        return (0 until sittingMinutes).all { i ->
            val row = rows[first + i * MINUTE_MILLIS] ?: return@all false
            !row.hasFlag(WearLinkProtocol.FLAG_OFF_BODY) && !row.hasFlag(WearLinkProtocol.FLAG_CHARGING)
        }
    }
}
