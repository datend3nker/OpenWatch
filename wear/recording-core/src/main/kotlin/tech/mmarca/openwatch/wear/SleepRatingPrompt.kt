package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Whether the watch asks, once, for the morning's 1 to 5 rating of the night ([tech.mmarca.openwatch.wearlink.WearLinkEntry.Type.SLEEP_RATING]).
 * It asks when all of these hold: the prompt is on; a night is known ([Night]: a sleep hold of at least [MIN_SLEEP_MILLIS] that has
 * ended) and the wearer woke from it no longer than [MAX_AFTER_WAKE_MILLIS] ago and at least [SETTLE_MILLIS] ago, so the first
 * minutes of the day are left alone; it is morning, [WINDOW_START_HOUR] to [WINDOW_END_HOUR] local time, so never at night;
 * sleep is not held now; no rating has been logged today, from the prompt or from the quick log; and the watch has not asked
 * today. A prompt the watch could not show (Do Not Disturb, a call) is not an ask: the caller does not record it, and the
 * answer stays "due" until the window or the wake's age runs out. Pure: the caller keeps the night and the day of the last
 * ask, and reads the day of the last rating.
 */
object SleepRatingPrompt {

    /** A night is a sleep hold this long at least: a nap is not rated. */
    const val MIN_SLEEP_MILLIS = 3 * 60 * 60_000L

    /** The wearer has been awake this long before the prompt, so it does not meet them at the first glance. */
    const val SETTLE_MILLIS = 10 * 60_000L

    /** A wake older than this is the day's, not the morning's. */
    const val MAX_AFTER_WAKE_MILLIS = 3 * 60 * 60_000L

    const val WINDOW_START_HOUR = 6
    const val WINDOW_END_HOUR = 12

    /** A night that ended: the sleep hold [fromMillis] to [wokeMillis], the last time it was seen held. */
    data class Night(val fromMillis: Long, val wokeMillis: Long) {
        val sleptMillis: Long get() = wokeMillis - fromMillis
    }

    /** Whether to ask now. [lastRatingMillis] and [lastAskedMillis] are the times of the newest rating and ask, null for none. */
    fun due(
        enabled: Boolean,
        nowMillis: Long,
        night: Night?,
        sleepHeld: Boolean,
        lastRatingMillis: Long?,
        lastAskedMillis: Long?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!enabled || sleepHeld || night == null) return false
        if (night.sleptMillis < MIN_SLEEP_MILLIS) return false
        val sinceWake = nowMillis - night.wokeMillis
        if (sinceWake < SETTLE_MILLIS || sinceWake > MAX_AFTER_WAKE_MILLIS) return false
        val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
        if (now.hour < WINDOW_START_HOUR || now.hour >= WINDOW_END_HOUR) return false
        val today = now.toLocalDate()
        return dayOf(lastRatingMillis, zone) != today && dayOf(lastAskedMillis, zone) != today
    }

    private fun dayOf(millis: Long?, zone: ZoneId): LocalDate? = millis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
}
