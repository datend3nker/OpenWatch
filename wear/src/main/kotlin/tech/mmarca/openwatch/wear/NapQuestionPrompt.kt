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
import java.text.DateFormat
import java.time.ZoneId
import java.util.Date
import tech.mmarca.openwatch.wear.NapQuestion.Open
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wearlink.WearLinkEntry
import tech.mmarca.openwatch.wearlink.WearLinkNapQuestions

/**
 * The watch's half of the nap questions ([NapQuestion] decides which and when): it keeps the list the phone sent
 * (`SET_PREF nap_questions`, [WearLinkNapQuestions]) and asks the due ones as a quiet notification each,
 * "Did you sleep from A to B?", with the two buttons Yes and No. A button goes to [NapAnswerReceiver], which logs the
 * answer as a [WearLinkEntry.Type.NAP_ANSWER] entry, so the phone has it with the next sync, and the question is taken
 * down and not asked again here, whatever the phone's list says until its next sync. Notification ids 8 and 9, channel
 * `nap_question` (low importance: no sound, no heads-up; the pulse is the monitor's own). Kept in the preferences, so a
 * restart loses nothing.
 */
internal class NapQuestionPrompt(
    private val context: Context,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val state = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The phone's list. False for a value that is none (the setting is refused, the old list stays). */
    fun set(value: String): Boolean {
        val questions = WearLinkNapQuestions.parse(value) ?: return false
        val open = questions.map { Open(it.fromMillis, it.toMillis) }
        state.edit {
            putString(KEY_LIST, value)
            // What the wearer answered here stays answered until the phone no longer lists it.
            putStringSet(KEY_ANSWERED, answered().filter { it in open }.map(::key).toSet())
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager != null) cancelAbsent(manager, open)
        return true
    }

    private fun open(): List<Open> = WearLinkNapQuestions.parse(state.getString(KEY_LIST, null) ?: WearLinkNapQuestions.NONE).orEmpty().map { Open(it.fromMillis, it.toMillis) }

    private fun answered(): Set<Open> = state.getStringSet(KEY_ANSWERED, emptySet()).orEmpty().mapNotNull(::parseKey).toSet()

    /** Asks what is due now. [ratingPending]: the morning's rating is on the screen and gets its turn first. */
    fun ask(manager: NotificationManager, enabled: Boolean, sleepHeld: Boolean, workoutRunning: Boolean, ratingPending: Boolean, screenTaken: Boolean) {
        val now = clock()
        val due = NapQuestion.due(
            enabled, now, open(), answered(), sleepHeld, workoutRunning, ratingPending,
            state.getLong(KEY_ASKED, 0L).takeIf { it > 0L }, zone(),
        )
        if (due.isEmpty() || screenTaken || manager.isDoNotDisturbOn) return
        if (!manager.areNotificationsEnabled() || !makeChannel(manager)) return
        // Asked, shown or not: a blocked channel is the wearer's answer for these hours.
        state.edit { putLong(KEY_ASKED, now) }
        Haptics.play(context, HapticCue.CHECK_IN)
        due.forEachIndexed { index, question -> manager.notify(NOTIFICATION_BASE + index, notification(question, index)) }
    }

    /** Takes the question [open] down and remembers it as answered; the button's receiver calls it. */
    fun answered(manager: NotificationManager, question: Open) {
        state.edit { putStringSet(KEY_ANSWERED, answered().plus(question).map(::key).toSet()) }
        manager.cancel(NOTIFICATION_BASE)
        manager.cancel(NOTIFICATION_BASE + 1)
        // The other one, still open, is shown again by the next prompt; here it stays up if it was asked.
    }

    private fun cancelAbsent(manager: NotificationManager, open: List<Open>) {
        if (open.isEmpty()) {
            manager.cancel(NOTIFICATION_BASE)
            manager.cancel(NOTIFICATION_BASE + 1)
        }
    }

    private fun makeChannel(manager: NotificationManager): Boolean {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.nap_question_channel), NotificationManager.IMPORTANCE_LOW).apply { enableVibration(false) },
        )
        return manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun notification(question: Open, index: Int): Notification {
        val text = context.getString(R.string.nap_question_text, time(question.fromMillis), time(question.toMillis))
        val noIcon: Icon? = null
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.nap_question_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .addAction(Notification.Action.Builder(noIcon, context.getString(R.string.nap_question_yes), answerIntent(question, index, true)).build())
            .addAction(Notification.Action.Builder(noIcon, context.getString(R.string.nap_question_no), answerIntent(question, index, false)).build())
            .setAutoCancel(false)
            .setTimeoutAfter(TIMEOUT_MILLIS)
            .build()
    }

    private fun answerIntent(question: Open, index: Int, slept: Boolean): PendingIntent = PendingIntent.getBroadcast(
        context,
        NOTIFICATION_BASE * 100 + index * 2 + if (slept) 1 else 0,
        Intent(context, NapAnswerReceiver::class.java).setAction(ACTION_ANSWER)
            .putExtra(EXTRA_FROM, question.fromMillis).putExtra(EXTRA_TO, question.toMillis).putExtra(EXTRA_SLEPT, slept),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun time(millis: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))

    companion object {
        private const val CHANNEL_ID = "nap_question"
        private const val PREFS = "nap_question_prompt"
        private const val KEY_LIST = "list"
        private const val KEY_ASKED = "asked"
        private const val KEY_ANSWERED = "answered"
        const val ACTION_ANSWER = "tech.mmarca.openwatch.wear.NAP_ANSWER"
        const val EXTRA_FROM = "from"
        const val EXTRA_TO = "to"
        const val EXTRA_SLEPT = "slept"

        // 8 and 9: two questions at most per prompt (7 is the sleep rating's).
        const val NOTIFICATION_BASE = 8

        /** Left unanswered, a question is gone from the screen after this; the next prompt asks it again. */
        private const val TIMEOUT_MILLIS = 3 * 60 * 60_000L

        private fun key(open: Open) = "${open.fromMillis}_${open.toMillis}"

        private fun parseKey(key: String): Open? {
            val parts = key.split('_')
            if (parts.size != 2) return null
            return Open(parts[0].toLongOrNull() ?: return null, parts[1].toLongOrNull() ?: return null)
        }
    }
}

/** A tap on Yes or No of a nap question: the answer is logged for the phone ([WearLinkEntry.Type.NAP_ANSWER]). */
class NapAnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != NapQuestionPrompt.ACTION_ANSWER) return
        val from = intent.getLongExtra(NapQuestionPrompt.EXTRA_FROM, 0L)
        val to = intent.getLongExtra(NapQuestionPrompt.EXTRA_TO, 0L)
        val slept = intent.getBooleanExtra(NapQuestionPrompt.EXTRA_SLEPT, false)
        val question = WearLinkNapQuestions.Question(from / MINUTE_MILLIS, to / MINUTE_MILLIS)
        val graph = context.wearGraph
        val pending = goAsync()
        Thread({
            try {
                val entry = WearLinkNapQuestions.answer(question, slept, System.currentTimeMillis())
                // An answer that cannot be made one (too old) is dropped, not asked again.
                if (entry != null) graph.entries.log(entry.type, entry.value, entry.second, atMillis = entry.epochMillis)
                context.getSystemService(NotificationManager::class.java)?.let { graph.sleepRatingPrompt.napQuestions.answered(it, Open(from, to)) }
            } finally {
                pending.finish()
            }
        }, "NapAnswer").start()
    }

    private companion object {
        const val MINUTE_MILLIS = 60_000L
    }
}
