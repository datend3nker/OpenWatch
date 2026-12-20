package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.ZoneId

/**
 * Whether the watch asks "Did you wake up by yourself?" ([tech.mmarca.openwatch.wearlink.WearLinkWokeQuestion]), once for
 * the night just ended. It asks when all of these hold: the setting is on; the night is a real one ([SleepRatingPrompt.Night],
 * at least [SleepRatingPrompt.MIN_SLEEP_MILLIS]); the wearer is up, which is [SETTLE_MILLIS] after the last minute of sleep and not
 * more than [MAX_AFTER_WAKE_MILLIS]; it is day, [WINDOW_START_HOUR] to [WINDOW_END_HOUR] local time, never at night; sleep is
 * not held now and no workout runs; the morning's rating is not waiting to be answered; the night's day was not answered
 * (on the watch or on the phone) and not asked here already. The day of a night is its wake-up's local day ([dayOf]).
 * Pure: the caller keeps the answered days and the day last asked.
 */
object WokeQuestion {
    /** The wearer has been up this long: the question does not meet them at the first glance, and "up" is not a pause in the night. */
    const val SETTLE_MILLIS = 15 * 60_000L

    /** A wake older than this is yesterday's question; the phone keeps asking it. */
    const val MAX_AFTER_WAKE_MILLIS = 8 * 60 * 60_000L

    const val WINDOW_START_HOUR = 7
    const val WINDOW_END_HOUR = 22

    /** The day (epoch day, local) a night belongs to: the day of its wake-up. */
    fun dayOf(wokeMillis: Long, zone: ZoneId): Long = Instant.ofEpochMilli(wokeMillis).atZone(zone).toLocalDate().toEpochDay()

    fun due(
        enabled: Boolean,
        nowMillis: Long,
        night: SleepRatingPrompt.Night?,
        sleepHeld: Boolean,
        workoutRunning: Boolean,
        ratingPending: Boolean,
        answeredDays: Set<Long>,
        askedDay: Long?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!enabled || sleepHeld || workoutRunning || ratingPending || night == null) return false
        if (night.sleptMillis < SleepRatingPrompt.MIN_SLEEP_MILLIS) return false
        val sinceWake = nowMillis - night.wokeMillis
        if (sinceWake < SETTLE_MILLIS || sinceWake > MAX_AFTER_WAKE_MILLIS) return false
        val hour = Instant.ofEpochMilli(nowMillis).atZone(zone).hour
        if (hour < WINDOW_START_HOUR || hour >= WINDOW_END_HOUR) return false
        val day = dayOf(night.wokeMillis, zone)
        return day !in answeredDays && day != askedDay
    }
}
