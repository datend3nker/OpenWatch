package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.ZoneId

/**
 * When the watch may try a daytime HRV window, and how many a day. By day there are no
 * sleep minute rows to read the stillness from (they are recorded in a sleep hold only), so
 * the recorder judges it from the accelerometer itself ([Stillness]) before and through a
 * window; this holds the timing and the budget, which are pure.
 *
 * A window is one minute of the raw pulse signal (a minute is as short as an RMSSD stays valid;
 * two minutes of a still wrist were too rare: 2 windows kept in 43 tries on a real day), tried
 * every [MIN_GAP_MILLIS] at most while the wrist is still, between [FIRST_HOUR] and [LAST_HOUR]
 * by the wearer's clock, and at most [MAX_WINDOWS_PER_DAY] a day: 40 minutes of light at most,
 * the budget that keeps its cost to under an hour a day. An attempt that finds the wrist moving
 * costs no light, only the accelerometer for [PROBE_MILLIS], so it is retried soon, but at most
 * [MAX_ATTEMPTS_PER_HOUR] times an hour to bound the wake lock.
 *
 * Source: RMSSD from a 10 s ECG at rest already correlates r = 0.85 with the 5-minute value and r = 0.99 at
 * 120 s (Munoz et al., PLoS One 2015;10:e0138921, doi:10.1371/journal.pone.0138921). That is ECG, not wrist
 * PPG, and norms of different window lengths are not interchangeable (Shaffer & Ginsberg, Front Public Health
 * 2017;5:258, doi:10.3389/fpubh.2017.00258), so a window is compared with the wearer's own one-minute baseline.
 * App heuristic: no published source for [MIN_GAP_MILLIS], [MAX_WINDOWS_PER_DAY], [PROBE_MILLIS], [MIN_CLEAN_BEATS].
 */
object DaytimeHrvSchedule {

    private const val MINUTE_MILLIS = 60_000L

    /** One window: the shortest the RMSSD stays valid on a resting pulse, short enough to stay still through. */
    const val WINDOW_MILLIS = MINUTE_MILLIS

    /**
     * Clean beats a window needs. A minute at rest holds 55 to 80; the library's
     * share of 0.6 clean intervals makes about 40 the floor already, and this is that floor, not a lower one.
     */
    const val MIN_CLEAN_BEATS = 40

    /** The accelerometer alone is read for this long before a window; the window starts only if the wrist was still. */
    const val PROBE_MILLIS = 15_000L

    /** The earliest the next attempt may be after a window that ran to its end. */
    const val MIN_GAP_MILLIS = 12 * MINUTE_MILLIS

    /** After a probe that saw movement, or a source that refused: a shorter wait, as no light was spent. */
    const val RETRY_GAP_MILLIS = 75_000L

    /** After a window that moved or gave too few beats: the light was spent, so wait longer than for a refusal. */
    const val SPOILED_GAP_MILLIS = 4 * MINUTE_MILLIS

    /** Windows started in a local day, kept or not; the daily battery budget. */
    const val MAX_WINDOWS_PER_DAY = 40

    /**
     * Attempts (a probe, with or without the window after it) started in any hour. Each holds the wake
     * lock for [PROBE_MILLIS] at least, so this bounds it to under four minutes an hour, half of what a
     * probe every 4 minutes cost before.
     */
    const val MAX_ATTEMPTS_PER_HOUR = 15

    private const val HOUR_MILLIS = 60 * MINUTE_MILLIS

    /** Daytime by the wearer's clock: from this hour (inclusive)... */
    const val FIRST_HOUR = 8

    /** ...to this one (exclusive); the night's windows take over from the sleep hold. */
    const val LAST_HOUR = 21

    enum class Outcome { STORED, SPOILED, NOT_STILL, REFUSED }

    /** Whether [nowMillis] is in the daytime hours of [zone]. */
    fun isDaytime(nowMillis: Long, zone: ZoneId): Boolean =
        Instant.ofEpochMilli(nowMillis).atZone(zone).hour in FIRST_HOUR until LAST_HOUR

    /** The start of the local day [nowMillis] is in; the budget counts from it. */
    fun startOfDay(nowMillis: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli()

    /** The earliest the next attempt may start, given when this one did and how it ended. */
    fun nextStartAfter(lastStartMillis: Long, outcome: Outcome): Long = lastStartMillis + when (outcome) {
        Outcome.STORED -> MIN_GAP_MILLIS
        Outcome.SPOILED -> SPOILED_GAP_MILLIS
        Outcome.NOT_STILL, Outcome.REFUSED -> RETRY_GAP_MILLIS
    }

    /**
     * Whether an attempt may start now: in the daytime hours, past [nextAllowedMillis], with window budget
     * left and fewer than [MAX_ATTEMPTS_PER_HOUR] attempts in the hour before ([attemptStarts]).
     */
    fun mayStart(
        nowMillis: Long,
        nextAllowedMillis: Long,
        startedToday: Int,
        zone: ZoneId,
        attemptStarts: Collection<Long> = emptyList(),
    ): Boolean =
        nowMillis >= nextAllowedMillis && startedToday < MAX_WINDOWS_PER_DAY && isDaytime(nowMillis, zone) &&
            attemptStarts.count { nowMillis - it < HOUR_MILLIS } < MAX_ATTEMPTS_PER_HOUR

    /**
     * Whether the window's end is clean enough to keep: the wrist stayed still ([moved] false), the
     * pulse sensor did not report the watch off the wrist at the end, and it has [minBeats] clean beats.
     */
    fun keep(moved: Boolean, offBodyAtEnd: Boolean, beats: Int, minBeats: Int): Boolean =
        !moved && !offBodyAtEnd && beats >= minBeats
}
