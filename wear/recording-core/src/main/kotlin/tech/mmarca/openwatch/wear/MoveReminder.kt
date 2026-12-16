package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.ZoneId
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * Whether the wearer has sat long enough to be reminded to move: the last [SITTING_MINUTES] closed
 * minutes each have a minute row of the watch ([WearLinkProtocol.SleepMinute]) that was worn and off
 * the charger, and fewer than [ACTIVE_STEPS] steps; all of them lie by day ([DAY_START_HOUR] to
 * [DAY_END_HOUR], local time, one day); and no reminder fell inside them, so a wearer who stays
 * seated is reminded again only after as long once more. The caller moves the last reminder's time
 * on while sleep is held or a workout runs, so neither counts as sitting.
 *
 * The window ends a minute before the newest row the watch stored, which must be under
 * [FRESH_MILLIS] old: a minute's row is stored some 90 s after it began and its steps a moment
 * later, so the window's minutes have both. A minute without its row is not
 * proof of sitting: the reminder waits. A few steps to the printer, under [ACTIVE_STEPS] a minute, do
 * not count as moving; a minute of walking does, and starts the count again.
 *
 * App heuristic: the fifty minutes and the hours are those Samsung's own inactivity alert uses on a
 * Galaxy Watch; that alert's sensor is Samsung's alone. The reading is of rows the watch keeps
 * anyway, so it costs no sensor and no wake-up. Pure.
 */
object MoveReminder {

    const val SITTING_MINUTES = 50
    const val ACTIVE_STEPS = 30
    const val DAY_START_HOUR = 8
    const val DAY_END_HOUR = 21

    private const val MINUTE_MILLIS = 60_000L

    /** The newest row is this recent at most: older, the watch stored nothing lately and nothing is known. */
    const val FRESH_MILLIS = 4 * 60_000L

    /** The first instant after the local day [nowMillis] falls in: a reminder the wearer paused for today waits until then. */
    fun endOfDayMillis(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    /** True when a reminder is due at [nowMillis]; [lastRemindedMillis] is the last one's time, 0 for none. */
    fun due(
        minutes: List<WearLinkProtocol.SleepMinute>,
        steps: List<WearLinkProtocol.StepMinute>,
        nowMillis: Long,
        lastRemindedMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        val latest = minutes.maxOfOrNull { it.epochMillis }?.takeIf { it >= nowMillis - FRESH_MILLIS } ?: return false
        val newest = latest - MINUTE_MILLIS
        val first = newest - (SITTING_MINUTES - 1) * MINUTE_MILLIS
        // A reminder comes after the run's minutes: the minute it falls in may start the next run.
        if (lastRemindedMillis >= first + MINUTE_MILLIS) return false
        val from = Instant.ofEpochMilli(first).atZone(zone)
        val until = Instant.ofEpochMilli(newest).atZone(zone)
        if (from.toLocalDate() != until.toLocalDate() || from.hour < DAY_START_HOUR || until.hour >= DAY_END_HOUR) return false
        val rows = minutes.associateBy { it.epochMillis }
        val stepsBy = steps.groupBy { it.epochMillis - Math.floorMod(it.epochMillis, MINUTE_MILLIS) }
            .mapValues { (_, list) -> list.sumOf { it.steps } }
        return (0 until SITTING_MINUTES).all { i ->
            val minute = first + i * MINUTE_MILLIS
            val row = rows[minute] ?: return@all false
            val worn = !row.hasFlag(WearLinkProtocol.FLAG_OFF_BODY) && !row.hasFlag(WearLinkProtocol.FLAG_CHARGING)
            worn && (stepsBy[minute] ?: 0) < ACTIVE_STEPS
        }
    }
}
