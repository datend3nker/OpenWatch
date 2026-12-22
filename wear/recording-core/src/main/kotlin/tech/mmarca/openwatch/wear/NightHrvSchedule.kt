package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.ZoneId
import tech.mmarca.openwatch.wearlink.WearLinkProtocol.FLAG_CHARGING
import tech.mmarca.openwatch.wearlink.WearLinkProtocol.FLAG_OFF_BODY
import tech.mmarca.openwatch.wearlink.WearLinkProtocol.FLAG_SCREEN_ON
import tech.mmarca.openwatch.wearlink.WearLinkProtocol.MinuteKind
import tech.mmarca.openwatch.wearlink.WearLinkProtocol.SleepMinute

/**
 * When the watch may take a night-time HRV window, and whether the arm
 * stayed still through one, both read from the sleep minute rows the watch
 * already records. A still arm is the one condition under which the PPG
 * beats are clean enough for millisecond intervals.
 *
 * The movement of a minute is `mv10` (see `sleep-minute-features.md`): 0
 * for a still minute. A minute only closes about 90 seconds after it
 * started, so the newest row is never the current minute.
 *
 * Source: a night's RMSSD as ln(RMSSD), averaged and read against the wearer's own baseline (Plews et al., Sports
 * Med 2013;43:773, doi:10.1007/s40279-013-0071-8); nocturnal ln RMSSD is reliable (Nuuttila et al., Int J Sports
 * Physiol Perform 2022;17:1296, doi:10.1123/ijspp.2022-0145). Five-minute windows follow the short-term HRV norm
 * (Shaffer & Ginsberg, Front Public Health 2017;5:258, doi:10.3389/fpubh.2017.00258).
 * App heuristic: no published source for [MIN_GAP_MILLIS], [RETRY_GAP_MILLIS], [MAX_WINDOWS_PER_NIGHT],
 * [MAX_WINDOW_MOVEMENT10], [NIGHT_STARTS_HOUR]: they bound the light and pick still minutes.
 */
object NightHrvSchedule {

    private const val MINUTE_MILLIS = 60_000L

    /** Still minutes in a row before a window starts: the wearer is lying quietly, most likely asleep. */
    const val STILL_MINUTES_BEFORE = 10

    /** The newest closed row may be this old: a minute closes 90 s late, plus a tick. */
    private const val MAX_ROW_AGE_MILLIS = 4 * MINUTE_MILLIS

    /** At most one window every 15 minutes (was 30: more samples a night for the HRV baseline). */
    const val MIN_GAP_MILLIS = 15 * MINUTE_MILLIS

    /**
     * Windows started in one night, kept or not: the night's budget of light. A window is five minutes
     * (`NightHrv.WINDOW_MILLIS`), so 24 are 120 minutes at most, where an 8.5 hour night at the
     * 15-minute gap could otherwise hold 34 (170 minutes). The 30-minute gap allowed 17 (85 minutes).
     * The in-process count includes every started window; after a restart it is recounted from the stored HRV rows only,
     * so a window that left none is not counted and the cap can then be exceeded.
     * The sleep hold already keeps the processor for the night, so this bounds the sensor light, not a wake lock.
     * It is a battery and storage cap of the recording, not a calculation: only the watch knows it, the shared
     * health-calculations library does not. App heuristic: no published source.
     */
    const val MAX_WINDOWS_PER_NIGHT = 24

    /** A night is counted from this local hour to the same hour the next day, so it never splits at midnight. */
    const val NIGHT_STARTS_HOUR = 12

    /** After a window the arm spoiled, the next try may come sooner. */
    const val RETRY_GAP_MILLIS = 10 * MINUTE_MILLIS

    /**
     * Movement a minute inside a window may show before the window is
     * dropped: `mv10`, so 1.0 on the scale where a restless minute is about 10.
     */
    const val MAX_WINDOW_MOVEMENT10 = 10

    /** A minute the window covers for less than this is an edge of it and is not judged by [wasStill]. */
    const val MIN_EDGE_OVERLAP_MILLIS = 30_000L

    /** The start of the night [nowMillis] belongs to in [zone]: the last [NIGHT_STARTS_HOUR] o'clock before it. */
    fun startOfNight(nowMillis: Long, zone: ZoneId): Long {
        val local = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val noon = local.toLocalDate().atTime(NIGHT_STARTS_HOUR, 0).atZone(zone)
        return (if (noon.toInstant().toEpochMilli() > nowMillis) local.toLocalDate().minusDays(1).atTime(NIGHT_STARTS_HOUR, 0).atZone(zone) else noon)
            .toInstant().toEpochMilli()
    }

    /** The earliest the next window may start, given when the last one did and whether it was spoiled. */
    fun nextStartAfter(lastStartMillis: Long, spoiled: Boolean): Long =
        lastStartMillis + if (spoiled) RETRY_GAP_MILLIS else MIN_GAP_MILLIS

    /**
     * Whether a window may start at [nowMillis]. [minutes] are the recent
     * rows, ascending. The last [STILL_MINUTES_BEFORE] consecutive minutes
     * must be recorded, still and neither charging, off the wrist nor with the
     * screen on. [startedTonight] windows started this night must be under [MAX_WINDOWS_PER_NIGHT].
     */
    fun mayStart(minutes: List<SleepMinute>, nowMillis: Long, nextAllowedMillis: Long, startedTonight: Int = 0): Boolean {
        if (nowMillis < nextAllowedMillis || startedTonight >= MAX_WINDOWS_PER_NIGHT) return false
        val newest = minutes.lastOrNull() ?: return false
        if (nowMillis - newest.epochMillis > MAX_ROW_AGE_MILLIS) return false
        val byMinute = minutes.associateBy { it.epochMillis }
        return (0 until STILL_MINUTES_BEFORE).all { back ->
            byMinute[newest.epochMillis - back * MINUTE_MILLIS]?.let(::isStill) == true
        }
    }

    /**
     * Whether every minute the window [startMillis, endMillis] covers, for at least
     * [MIN_EDGE_OVERLAP_MILLIS] where it is the window's first minute, is recorded and (near)
     * still. A minute missing from [minutes] is not proof of stillness. Only the window's first
     * minute overlaps it by mere seconds and is let go below that: what moved in it mostly moved
     * before the window, the watch waking up (a window that began 7 s before a minute ended was
     * dropped for the 4.2 of that minute's movement). The last minute is judged all the same,
     * however little of it the window reaches, since movement there happened inside the window.
     */
    fun wasStill(minutes: List<SleepMinute>, startMillis: Long, endMillis: Long): Boolean {
        val byMinute = minutes.associateBy { it.epochMillis }
        val firstMinute = startMillis - startMillis % MINUTE_MILLIS
        var minute = firstMinute
        while (minute <= endMillis) {
            val overlap = minOf(endMillis, minute + MINUTE_MILLIS) - maxOf(startMillis, minute)
            val exempt = minute == firstMinute && overlap < MIN_EDGE_OVERLAP_MILLIS
            if (!exempt && overlap > 0) {
                val row = byMinute[minute] ?: return false
                if (!hasNoDisturbance(row) || row.movement10 > MAX_WINDOW_MOVEMENT10) return false
            }
            minute += MINUTE_MILLIS
        }
        return true
    }

    /** Whether the rows reach the minute the window ended in, so [wasStill] can judge it. */
    fun covers(minutes: List<SleepMinute>, endMillis: Long): Boolean =
        minutes.any { it.epochMillis >= endMillis - endMillis % MINUTE_MILLIS }

    private fun isStill(row: SleepMinute): Boolean = hasNoDisturbance(row) && row.movement10 == 0

    private fun hasNoDisturbance(row: SleepMinute): Boolean =
        row.kind == MinuteKind.RAW && row.flags and (FLAG_CHARGING or FLAG_OFF_BODY or FLAG_SCREEN_ON) == 0
}
