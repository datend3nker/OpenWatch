package tech.mmarca.openwatch.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wearlink.WearLinkEntry

/**
 * Asks, once on a morning, how the wearer slept ([SleepRatingPrompt] decides when): a quiet notification,
 * one soft pulse ([HapticCue.CHECK_IN]), whose tap opens the quick log's stepper for
 * [WearLinkEntry.Type.SLEEP_RATING] (`MainActivity.EXTRA_ROUTE`), so the answer is logged through [EntryLog] like any entry.
 * The notification is taken down when a rating is logged ([WearGraph]) and goes by itself after [TIMEOUT_MILLIS].
 *
 * It learns the night from the sleep hold ([sleepHolding]), looked at with each minute the watch stores: the
 * hold's first look is the night's start, its last look held the wake. The look is kept in the watch's preferences
 * (a restart loses nothing) and the wake is the last look that held, never the time the watch was put on again,
 * so a night's end the watch spent on a table is no morning. While Do Not Disturb is on (bedtime mode too), a
 * workout runs or a call or a measurement needs the screen, it waits and asks later in the morning window, with
 * nothing recorded as asked. Off with the `sleep_rating_prompt` setting. Notification id 7, channel `sleep_rating`
 * (low importance: no sound, the pulse is the monitor's own). One per process, held by `WearGraph`.
 */
internal class SleepRatingPromptMonitor(
    private val context: Context,
    private val store: MetricStore,
    private val debug: DebugProtocol,
    private val settings: () -> WatchPreferences,
    private val sleepHolding: () -> Boolean,
    private val workoutRunning: () -> Boolean,
    /** Whether a call rings on the watch or a measurement runs. */
    private val screenTaken: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Writes an entry the monitor settles itself (the alarm clock's answer to the wake-up question); true when kept. */
    private val logEntry: (WearLinkEntry) -> Boolean = { false },
) {
    /** The phone's nap questions, asked after the rating in the same prompt ([NapQuestionPrompt]). */
    val napQuestions = NapQuestionPrompt(context, clock, zone)

    /** "Did you wake up by yourself?", asked after the rating and the nap questions had their turn ([WokeQuestionPrompt]). */
    val wokeQuestion = WokeQuestionPrompt(context, clock, zone)

    private var scope: CoroutineScope? = null

    @Volatile
    private var lastCheck = 0L

    private val state = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Looks at each write of the minutes. Main thread. */
    fun start() {
        if (scope != null) return
        val looking = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = looking
        looking.launch {
            store.updates(WearMetrics.SLEEP_MINUTES).drop(1).conflate().collect {
                val now = clock()
                if (now - lastCheck < CHECK_MILLIS) return@collect
                lastCheck = now
                check()
            }
        }
    }

    fun stop() {
        scope?.cancel()
        scope = null
    }

    /** One look: follows the hold, then asks if [SleepRatingPrompt.due] and nothing needs the screen. */
    internal fun check() {
        val now = clock()
        if (sleepHolding()) {
            // The first look of a hold is its start; every look is the latest that held.
            state.edit {
                if (!state.contains(KEY_HOLD_FROM)) putLong(KEY_HOLD_FROM, now)
                putLong(KEY_HOLD_SEEN, now)
            }
            return
        }
        if (state.contains(KEY_HOLD_FROM)) archiveHold(now)
        askRating(now)
        askNaps(now)
        askWoke(now)
    }

    /** The morning question about the wake-up, once the rating is not waiting; the watch's alarm clock settles it when it clearly rang. */
    private fun askWoke(now: Long) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val ratingPending = manager.activeNotifications.any { it.id == NOTIFICATION_ID }
        val night = if (state.contains(KEY_NIGHT_WOKE)) SleepRatingPrompt.Night(state.getLong(KEY_NIGHT_FROM, 0L), state.getLong(KEY_NIGHT_WOKE, 0L)) else null
        wokeQuestion.ask(
            manager, settings().sleepRatingPrompt, night, workoutRunning(), ratingPending, screenTaken(),
            alarmLooks = { store.since(WearMetrics.ALARM_SAMPLES, now - ALARM_LOOK_REACH_MILLIS, ALARM_LOOK_LIMIT) },
            log = logEntry,
        )
    }

    /** The nap questions the phone has open, once the rating has had its turn. */
    private fun askNaps(now: Long) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val ratingPending = manager.activeNotifications.any { it.id == NOTIFICATION_ID }
        napQuestions.ask(manager, settings().sleepRatingPrompt, false, workoutRunning(), ratingPending, screenTaken())
    }

    private fun askRating(now: Long) {
        val night = if (state.contains(KEY_NIGHT_WOKE)) SleepRatingPrompt.Night(state.getLong(KEY_NIGHT_FROM, 0L), state.getLong(KEY_NIGHT_WOKE, 0L)) else null
        val asked = state.getLong(KEY_ASKED, 0L).takeIf { it > 0L }
        val day = zone()
        if (!SleepRatingPrompt.due(settings().sleepRatingPrompt, now, night, false, lastRating(now, day), asked, day)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // Later, with nothing recorded: the screen or the wearer's quiet is not ours to take.
        if (workoutRunning() || screenTaken() || manager.isDoNotDisturbOn) return
        if (!manager.areNotificationsEnabled() || !makeChannel(manager)) return
        // Asked, shown or not: a blocked channel is the wearer's answer for the morning.
        state.edit { putLong(KEY_ASKED, now) }
        debug.event("SleepRatingPrompt", "due")
        Haptics.play(context, HapticCue.CHECK_IN)
        manager.notify(NOTIFICATION_ID, notification())
        // A rating or the switch-off that landed after the due check cancelled nothing: take the prompt down.
        if (!settings().sleepRatingPrompt || lastRating(now, day) != null) manager.cancel(NOTIFICATION_ID)
    }

    /**
     * Keeps the hold that just ended as the night. A hold that starts within [MERGE_GAP_MILLIS] of the saved night's
     * wake (the recorder restarted at 04:30 and found the sleep again) continues that night instead of replacing
     * it with a shorter one that [SleepRatingPrompt.due] would reject.
     */
    private fun archiveHold(now: Long) {
        val from = state.getLong(KEY_HOLD_FROM, now)
        val seen = state.getLong(KEY_HOLD_SEEN, now)
        val previousWoke = state.getLong(KEY_NIGHT_WOKE, Long.MIN_VALUE)
        val continues = state.contains(KEY_NIGHT_WOKE) && from - previousWoke in 0..MERGE_GAP_MILLIS
        state.edit {
            if (!continues) putLong(KEY_NIGHT_FROM, from)
            putLong(KEY_NIGHT_WOKE, seen)
            remove(KEY_HOLD_FROM)
            remove(KEY_HOLD_SEEN)
        }
    }

    /** The newest rating logged on the watch today, from the quick log or this prompt; null for none. */
    private fun lastRating(now: Long, day: ZoneId): Long? {
        val startOfDay = Instant.ofEpochMilli(now).atZone(day).toLocalDate().atStartOfDay(day).toInstant().toEpochMilli()
        // The store's limit counts every entry, so read on, page by page, until a rating or today's end.
        var after = startOfDay - 1
        var newest: Long? = null
        while (true) {
            val page = store.since(WearMetrics.ENTRIES, after, ENTRIES)
            page.filter { it.type == WearLinkEntry.Type.SLEEP_RATING }.maxOfOrNull { it.epochMillis }?.let { newest = maxOf(newest ?: it, it) }
            if (page.size < ENTRIES) break
            val last = page.last().epochMillis
            if (last <= after) break
            after = last
        }
        return newest
    }

    /** False when the wearer switched the channel off. Low importance: no sound, no heads-up. */
    private fun makeChannel(manager: NotificationManager): Boolean {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.sleep_rating_channel), NotificationManager.IMPORTANCE_LOW).apply {
                // The pulse is the monitor's own.
                enableVibration(false)
            },
        )
        return manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            // A notification's activity intent starts a task of its own; no flag (WearRecents).
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, WearRoutes.logValue(WearLinkEntry.Type.SLEEP_RATING)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.sleep_rating_title))
            .setContentText(context.getString(R.string.sleep_rating_body))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MILLIS)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "sleep_rating"
        private const val PREFS = "sleep_rating_prompt"
        private const val KEY_HOLD_FROM = "hold_from"
        private const val KEY_HOLD_SEEN = "hold_seen"
        private const val KEY_NIGHT_FROM = "night_from"
        private const val KEY_NIGHT_WOKE = "night_woke"
        private const val KEY_ASKED = "asked"

        // 1 is the link's, 2 WearPhoneRequests', 3 the workout's, 4 SyncReminder's, 5 ActivityDetectionMonitor's, 6 MoveReminderMonitor's.
        const val NOTIFICATION_ID = 7

        /** The alarm clock's looks the wake-up question reads: the day before the look, at most this many. */
        private const val ALARM_LOOK_REACH_MILLIS = 12 * 60 * 60_000L
        private const val ALARM_LOOK_LIMIT = 200

        /** At most one look a minute, as the minutes arrive. */
        private const val CHECK_MILLIS = 60_000L
        private const val ENTRIES = 500

        /** A hold this soon after the saved night's wake is the same night. */
        private const val MERGE_GAP_MILLIS = 90 * 60_000L

        /** Left unanswered, the question is gone after this. */
        private const val TIMEOUT_MILLIS = 2 * 60 * 60_000L
    }
}
