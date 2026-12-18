package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.ZoneId

/**
 * When the watch may try a daytime HRV window, and how many a day. By day there are no
 * sleep minute rows to read the stillness from (they are recorded in a sleep hold only), so
 * the recorder judges it from the accelerometer itself ([Stillness]) before and through a
 * window; this holds the timing and the budget, which are pure.
 *
 * A window is two minutes of the raw pulse signal, tried every [MIN_GAP_MILLIS] at most while
 * the wrist is still, between [FIRST_HOUR] and [LAST_HOUR] by the wearer's clock, and at most
 * [MAX_WINDOWS_PER_DAY] a day: the budget that keeps the light's cost to under an hour a day.
 */
object DaytimeHrvSchedule {

    private const val MINUTE_MILLIS = 60_000L

    /** One window: long enough for the beats of a clean RMSSD, short enough to stay still through. */
    const val WINDOW_MILLIS = 2 * MINUTE_MILLIS

    /** The accelerometer alone is read for this long before a window; the window starts only if the wrist was still. */
    const val PROBE_MILLIS = 30_000L

    /** The earliest the next attempt may be after a window that ran to its end. */
    const val MIN_GAP_MILLIS = 12 * MINUTE_MILLIS

    /** After a probe that saw movement, or a source that refused: a shorter wait, as no light was spent. */
    const val RETRY_GAP_MILLIS = 4 * MINUTE_MILLIS

    /** After a window that moved or gave too few beats: the light was spent, so wait longer than for a refusal. */
    const val SPOILED_GAP_MILLIS = 8 * MINUTE_MILLIS

    /** Windows started in a local day, kept or not; the daily battery budget. */
    const val MAX_WINDOWS_PER_DAY = 24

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

    /** Whether an attempt may start now: in the daytime hours, past [nextAllowedMillis], with budget left. */
    fun mayStart(nowMillis: Long, nextAllowedMillis: Long, startedToday: Int, zone: ZoneId): Boolean =
        nowMillis >= nextAllowedMillis && startedToday < MAX_WINDOWS_PER_DAY && isDaytime(nowMillis, zone)

    /**
     * Whether the window's end is clean enough to keep: the wrist stayed still ([moved] false), the
     * pulse sensor did not report the watch off the wrist at the end, and it has [minBeats] clean beats.
     */
    fun keep(moved: Boolean, offBodyAtEnd: Boolean, beats: Int, minBeats: Int): Boolean =
        !moved && !offBodyAtEnd && beats >= minBeats
}
