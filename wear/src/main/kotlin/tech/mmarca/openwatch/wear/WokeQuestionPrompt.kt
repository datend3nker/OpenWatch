package tech.mmarca.openwatch.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.core.content.edit
import java.time.ZoneId
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSample
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkWokeQuestion

/**
 * The watch's half of "Did you wake up by yourself?" ([WokeQuestion] decides when, [WearLinkWokeQuestion] is the link): a
 * quiet notification with Yes and No for the night the sleep hold just ended, asked once. The answer is logged as a
 * [WearLinkEntry.Type.WOKE_ANSWER] entry, which the phone has with the next sync. A night is not asked when the phone
 * answered it (`SET_PREF woke_answered`, [setAnswered]) or when the watch's own alarm clock clearly rang at the wake-up
 * ([WearLinkWokeQuestion.alarmProof]): then the entry is logged as the alarm's (the one case a question is skipped). A
 * night left unanswered here is not lost: the phone asks it with its card and notification until it is answered.
 * Notification id 10, channel `woke_question` (low importance: no sound, the pulse is the prompt's own).
 */
internal class WokeQuestionPrompt(
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val state = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The phone's days with an answer. False for a value that is none (the setting is refused, the old list stays). */
    fun setAnswered(value: String): Boolean {
        val days = WearLinkWokeQuestion.parse(value) ?: return false
        state.edit { putString(KEY_PHONE, WearLinkWokeQuestion.format(days)) }
        val asked = state.getLong(KEY_ASKED_DAY, -1L)
        if (asked in days) context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        return true
    }

    private fun answeredDays(): Set<Long> =
        (WearLinkWokeQuestion.parse(state.getString(KEY_PHONE, null) ?: WearLinkWokeQuestion.NONE).orEmpty() +
            state.getStringSet(KEY_OWN, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }).toSet()

    /**
     * Asks now if [WokeQuestion.due]. [alarmLooks]: what the watch's alarm clock showed lately; [log] writes the answer entry
     * and tells whether it was kept (an answer that is not kept is asked again).
     */
    fun ask(
        manager: NotificationManager,
        enabled: Boolean,
        night: SleepRatingPrompt.Night?,
        workoutRunning: Boolean,
        ratingPending: Boolean,
        screenTaken: Boolean,
        alarmLooks: () -> List<WearLinkAlarmSample>,
        log: (WearLinkEntry) -> Boolean,
    ) {
        val now = clock()
        val askedDay = state.getLong(KEY_ASKED_DAY, -1L).takeIf { it >= 0L }
        if (!WokeQuestion.due(enabled, now, night, false, workoutRunning, ratingPending, answeredDays(), askedDay, zone())) return
        night ?: return
        val day = WokeQuestion.dayOf(night.wokeMillis, zone())
        // An alarm that clearly rang is the answer: nobody is asked what the clock already says.
        val proven = WearLinkWokeQuestion.alarmProof(night.wokeMillis, alarmLooks().map { it.sampledAtMillis to it.setForMillis })
        if (proven) {
            val entry = WearLinkWokeQuestion.answer(night.wokeMillis, natural = false, answeredAtMillis = now, automatic = true)
            if (entry != null && log(entry)) remember(day)
            return
        }
        if (screenTaken || manager.isDoNotDisturbOn) return
        if (!manager.areNotificationsEnabled() || !makeChannel(manager)) return
        // Asked, shown or not: a blocked channel is the wearer's answer here; the phone asks it too.
        state.edit { putLong(KEY_ASKED_DAY, day) }
        Haptics.play(context, HapticCue.CHECK_IN)
        manager.notify(NOTIFICATION_ID, notification(night.wokeMillis))
    }

    /** Takes the question down and remembers the night as answered; the button's receiver calls it. */
    fun answered(manager: NotificationManager, wakeMillis: Long) {
        remember(WokeQuestion.dayOf(wakeMillis, zone()))
        manager.cancel(NOTIFICATION_ID)
    }

    private fun remember(day: Long) {
        state.edit { putStringSet(KEY_OWN, (state.getStringSet(KEY_OWN, emptySet()).orEmpty() + day.toString()).toList().takeLast(KEEP_DAYS).toSet()) }
    }

    private fun makeChannel(manager: NotificationManager): Boolean {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.woke_question_channel), NotificationManager.IMPORTANCE_LOW).apply { enableVibration(false) },
        )
        return manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun notification(wakeMillis: Long): Notification {
        val noIcon: Icon? = null
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.woke_question_title))
            .setContentText(context.getString(R.string.woke_question_text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .addAction(Notification.Action.Builder(noIcon, context.getString(R.string.nap_question_yes), answerIntent(wakeMillis, true)).build())
            .addAction(Notification.Action.Builder(noIcon, context.getString(R.string.nap_question_no), answerIntent(wakeMillis, false)).build())
            .setAutoCancel(false)
            .setTimeoutAfter(TIMEOUT_MILLIS)
            .build()
    }

    private fun answerIntent(wakeMillis: Long, natural: Boolean): PendingIntent = PendingIntent.getBroadcast(
        context,
        NOTIFICATION_ID * 100 + if (natural) 1 else 0,
        Intent(context, WokeAnswerReceiver::class.java).setAction(ACTION_ANSWER)
            .putExtra(EXTRA_WAKE, wakeMillis).putExtra(EXTRA_NATURAL, natural),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        private const val CHANNEL_ID = "woke_question"
        private const val PREFS = "woke_question_prompt"
        private const val KEY_PHONE = "phone_answered"
        private const val KEY_OWN = "own_answered"
        private const val KEY_ASKED_DAY = "asked_day"
        private const val KEEP_DAYS = 8
        const val ACTION_ANSWER = "tech.mmarca.openwatch.wear.WOKE_ANSWER"
        const val EXTRA_WAKE = "wake"
        const val EXTRA_NATURAL = "natural"

        // 7 is the sleep rating's, 8 and 9 the nap questions'.
        const val NOTIFICATION_ID = 10

        /** Left unanswered, the question is gone from the screen after this; the phone still asks it. */
        private const val TIMEOUT_MILLIS = 6 * 60 * 60_000L
    }
}

/** A tap on Yes or No of the wake-up question: the answer is logged for the phone ([WearLinkEntry.Type.WOKE_ANSWER]). */
class WokeAnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WokeQuestionPrompt.ACTION_ANSWER) return
        val wake = intent.getLongExtra(WokeQuestionPrompt.EXTRA_WAKE, 0L)
        val natural = intent.getBooleanExtra(WokeQuestionPrompt.EXTRA_NATURAL, false)
        val graph = context.wearGraph
        val pending = goAsync()
        Thread({
            try {
                val entry = WearLinkWokeQuestion.answer(wake, natural, System.currentTimeMillis())
                // An answer that cannot be made one (too old) is dropped; a write that fails leaves the question for the phone.
                val kept = entry != null && graph.entries.log(entry.type, entry.value, entry.second, atMillis = entry.epochMillis)
                context.getSystemService(NotificationManager::class.java)?.let { manager ->
                    if (kept || entry == null) graph.sleepRatingPrompt.wokeQuestion.answered(manager, wake)
                }
            } finally {
                pending.finish()
            }
        }, "WokeAnswer").start()
    }
}
