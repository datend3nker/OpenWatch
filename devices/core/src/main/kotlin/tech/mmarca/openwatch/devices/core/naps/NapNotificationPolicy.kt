package tech.mmarca.openwatch.devices.core.naps

import java.time.Instant
import java.time.ZoneId

/**
 * When the phone shows a nap question as a notification, for the question the watch did not get to ask: at once
 * when the candidate is first seen, then again every [REPOST_MILLIS] while it stays unanswered, at most
 * [MAX_REPOSTS_PER_DAY] times a day, and never between 22:00 and 07:00 (nothing is posted then, a later look posts it).
 * Pure: the notifier keeps the [State] of each candidate.
 */
object NapNotificationPolicy {
    const val REPOST_MILLIS = 3 * 60 * 60_000L
    const val MAX_REPOSTS_PER_DAY = 4
    const val QUIET_FROM_HOUR = 22
    const val QUIET_UNTIL_HOUR = 7

    /** What was posted for one candidate: the time of the last post, and how many reposts [day] (epoch day) has had. */
    data class State(val lastPostedMillis: Long, val day: Long, val repostsOnDay: Int)

    fun quiet(nowMillis: Long, zone: ZoneId): Boolean {
        val hour = Instant.ofEpochMilli(nowMillis).atZone(zone).hour
        return hour >= QUIET_FROM_HOUR || hour < QUIET_UNTIL_HOUR
    }

    /** Whether to post now for a candidate that was posted as [state] (null: never). */
    fun due(state: State?, nowMillis: Long, zone: ZoneId): Boolean {
        if (quiet(nowMillis, zone)) return false
        if (state == null) return true
        if (nowMillis - state.lastPostedMillis < REPOST_MILLIS) return false
        return repostsToday(state, nowMillis, zone) < MAX_REPOSTS_PER_DAY
    }

    /** The state after posting at [nowMillis]: a first post is no repost. */
    fun posted(state: State?, nowMillis: Long, zone: ZoneId): State {
        val day = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().toEpochDay()
        val reposts = if (state == null) 0 else repostsToday(state, nowMillis, zone) + 1
        return State(nowMillis, day, reposts)
    }

    private fun repostsToday(state: State, nowMillis: Long, zone: ZoneId): Int {
        val day = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().toEpochDay()
        return if (state.day == day) state.repostsOnDay else 0
    }
}
