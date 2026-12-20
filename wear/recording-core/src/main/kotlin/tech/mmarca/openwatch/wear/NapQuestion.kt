package tech.mmarca.openwatch.wear

import java.time.Instant
import java.time.ZoneId

/**
 * Which of the phone's open nap questions ("Did you sleep from A to B?", [tech.mmarca.openwatch.wearlink.WearLinkNapQuestions])
 * the watch asks now. Each is a question of its own, answered with yes or no, and a no never cancels the others. It asks
 * when all of these hold: the setting is on; the wearer is not asleep or in bed at night (the daytime window,
 * [WINDOW_START_HOUR] to [WINDOW_END_HOUR] local time, and no sleep hold), not in a workout, and the morning's rating is not
 * waiting to be answered; the watch has not asked in the last [REASK_MILLIS] (so a no, or a question left unanswered, is
 * not asked again before then); and the wearer has been up for at least [SETTLE_MILLIS] since the nap
 * ended. At most [MAX_PER_PROMPT] questions, oldest first; a question answered on the watch already, or older than
 * [MAX_AGE_MILLIS] (the phone drops it by then), is not one. Pure: the caller keeps the answers and the time of the last ask.
 */
object NapQuestion {

    const val MAX_PER_PROMPT = 2

    /** After an ask, and after a no, the watch waits this long before the next prompt. */
    const val REASK_MILLIS = 3 * 60 * 60_000L

    /** A question about a nap that ended this recently waits: the wearer has just woken. */
    const val SETTLE_MILLIS = 10 * 60_000L

    /** The phone expires a question after three days; the watch never asks one older. */
    const val MAX_AGE_MILLIS = 3 * 24 * 60 * 60_000L

    const val WINDOW_START_HOUR = 7
    const val WINDOW_END_HOUR = 22

    /** A question: the nap's span in epoch milliseconds, whole minutes. */
    data class Open(val fromMillis: Long, val toMillis: Long)

    fun due(
        enabled: Boolean,
        nowMillis: Long,
        open: List<Open>,
        answered: Set<Open>,
        sleepHeld: Boolean,
        workoutRunning: Boolean,
        ratingPending: Boolean,
        lastAskedMillis: Long?,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<Open> {
        if (!enabled || sleepHeld || workoutRunning || ratingPending) return emptyList()
        val hour = Instant.ofEpochMilli(nowMillis).atZone(zone).hour
        if (hour < WINDOW_START_HOUR || hour >= WINDOW_END_HOUR) return emptyList()
        if (lastAskedMillis != null && nowMillis - lastAskedMillis < REASK_MILLIS) return emptyList()
        return open.asSequence()
            .filter { it !in answered && it.toMillis > it.fromMillis }
            .filter { nowMillis - it.toMillis in SETTLE_MILLIS..MAX_AGE_MILLIS }
            .sortedBy { it.fromMillis }
            .take(MAX_PER_PROMPT)
            .toList()
    }
}
