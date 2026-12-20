package tech.mmarca.openwatch.devices.core.naps

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.devices.core.R

/**
 * The phone's quiet fallback for a nap question the watch did not get to ask: a notification each for the oldest open
 * candidates ([MAX_SHOWN]), "Did you sleep from A to B?", Yes and No answering without the app opening
 * ([NapAnswerReceiver]). Channel `nap_question`, low importance: no sound, no heads-up. [NapNotificationPolicy] says
 * when one is posted, again; an answered or expired candidate's is taken down, whoever answered. After each estimate
 * ([onRefresh]) it is looked at again. Posts nothing without the notification permission.
 */
@Singleton
class NapQuestionNotifier(
    private val context: Context,
    private val store: Lazy<NapCandidateStore>,
    private val prefs: SharedPreferences,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : NapCandidateObserver {

    @Inject
    constructor(@ApplicationContext context: Context, store: Lazy<NapCandidateStore>) :
        this(context, store, context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    override fun onState(candidate: NapCandidate, state: NapState) {
        if (state != NapState.UNANSWERED) cancel(candidate.id)
    }

    override fun onRefresh(now: Instant) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val open = store.get().open(now)
        val openIds = open.map { it.id }.toSet()
        // What is no longer open is taken down (answered on the watch, or expired), what is shown stays unless it is due.
        for (id in manager.activeNotifications.filter { it.tag == TAG }.map { it.id }) if (id !in openIds) cancel(id)
        forgetAnswered(openIds)
        if (!manager.areNotificationsEnabled()) return
        val due = open.take(MAX_SHOWN).filter { NapNotificationPolicy.due(stateOf(it.id), now.toEpochMilli(), zone()) }
        if (due.isEmpty()) return
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.nap_question_channel), NotificationManager.IMPORTANCE_LOW)
        channel.setSound(null, null)
        channel.enableVibration(false)
        manager.createNotificationChannel(channel)
        if (manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) return
        for (candidate in due) {
            manager.notify(TAG, candidate.id, notification(candidate))
            prefs.edit { putString(KEY + candidate.id, encode(NapNotificationPolicy.posted(stateOf(candidate.id), now.toEpochMilli(), zone()))) }
        }
    }

    private fun cancel(id: Int) {
        context.getSystemService(NotificationManager::class.java)?.cancel(TAG, id)
        prefs.edit { remove(KEY + id) }
    }

    private fun forgetAnswered(openIds: Set<Int>) {
        val stale = prefs.all.keys.filter { it.startsWith(KEY) && it.removePrefix(KEY).toIntOrNull() !in openIds }
        if (stale.isNotEmpty()) prefs.edit { stale.forEach { remove(it) } }
    }

    private fun notification(candidate: NapCandidate) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_activity_recording)
        .setContentTitle(context.getString(R.string.nap_question_title))
        .setContentText(question(context, candidate, zone()))
        .setStyle(NotificationCompat.BigTextStyle().bigText(question(context, candidate, zone())))
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setSilent(true)
        .setOnlyAlertOnce(true)
        .setAutoCancel(false)
        .setContentIntent(context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        })
        .addAction(0, context.getString(R.string.nap_question_yes), answer(candidate.id, true))
        .addAction(0, context.getString(R.string.nap_question_no), answer(candidate.id, false))
        .build()

    private fun answer(id: Int, slept: Boolean): PendingIntent = PendingIntent.getBroadcast(
        context,
        id * 2 + if (slept) 1 else 0,
        Intent(context, NapAnswerReceiver::class.java).setAction(NapAnswerReceiver.ACTION_ANSWER)
            .putExtra(NapAnswerReceiver.EXTRA_ID, id).putExtra(NapAnswerReceiver.EXTRA_SLEPT, slept),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun stateOf(id: Int): NapNotificationPolicy.State? = prefs.getString(KEY + id, null)?.let(::decode)

    companion object {
        const val CHANNEL_ID = "nap_question"
        private const val TAG = "nap_question"
        private const val PREFS = "nap_question_notifications"
        private const val KEY = "posted_"
        const val MAX_SHOWN = 3

        /** "Did you sleep from A to B?" for a candidate, the times in the phone's own style. */
        fun question(context: Context, candidate: NapCandidate, zone: ZoneId): String {
            val format = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
            return context.getString(
                R.string.nap_question_text,
                format.format(candidate.from.atZone(zone)),
                format.format(candidate.to.atZone(zone)),
            )
        }

        private fun encode(s: NapNotificationPolicy.State) = "${s.lastPostedMillis},${s.day},${s.repostsOnDay}"

        private fun decode(text: String): NapNotificationPolicy.State? {
            val f = text.split(',')
            if (f.size != 3) return null
            return NapNotificationPolicy.State(f[0].toLongOrNull() ?: return null, f[1].toLongOrNull() ?: return null, f[2].toIntOrNull() ?: return null)
        }
    }
}

/** Yes or No on a nap question's notification: the answer goes to the store, the notification is taken down, the app stays closed. */
@AndroidEntryPoint
class NapAnswerReceiver : BroadcastReceiver() {

    @Inject
    lateinit var store: NapCandidateStore

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ANSWER) return
        val id = intent.getIntExtra(EXTRA_ID, -1)
        answered(store, id, intent.getBooleanExtra(EXTRA_SLEPT, false), Instant.now())
        context.getSystemService(NotificationManager::class.java)?.cancel("nap_question", id)
    }

    companion object {
        const val ACTION_ANSWER = "tech.mmarca.openwatch.devices.core.naps.ANSWER"
        const val EXTRA_ID = "id"
        const val EXTRA_SLEPT = "slept"

        /** The receiver's work: false for a question that is gone (answered on the watch or expired meanwhile). */
        internal fun answered(store: NapCandidateStore, id: Int, slept: Boolean, now: Instant): Boolean = id >= 0 && store.answerCandidate(id, slept, now)
    }
}
