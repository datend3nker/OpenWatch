package tech.mmarca.openwatch.devices.core.woke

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
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.devices.core.R
import tech.mmarca.openwatch.devices.core.naps.NapNotificationPolicy

/**
 * The phone's quiet notification for "Did you wake up by yourself?" when the watch did not get to ask it (none, not
 * worn, not in reach): Yes and No answer it without the app opening ([WokeAnswerReceiver]). Channel `woke_question`,
 * low importance: no sound, no heads-up. [NapNotificationPolicy] says when it is posted, again (never between 22:00 and
 * 07:00, which is also when nobody is asked: the wearer has to be up). Taken down when the night is answered, whoever
 * answers, and when it is no longer the open one. Posts nothing without the notification permission.
 */
@Singleton
class WokeQuestionNotifier(
    private val context: Context,
    private val store: Lazy<WokeQuestionStore>,
    private val prefs: SharedPreferences,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : WokeQuestionObserver {

    @Inject
    constructor(@ApplicationContext context: Context, store: Lazy<WokeQuestionStore>) :
        this(context, store, context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    override fun onChange(now: Instant) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val open = store.get().open(now.toEpochMilli(), zone())
        for (id in manager.activeNotifications.filter { it.tag == TAG }.map { it.id }) if (id.toLong() != open?.day) cancel(manager, id)
        // The watch asks first: the phone's own comes a while after the card shows.
        if (open == null || now.toEpochMilli() - open.wakeMillis < NOTIFY_AFTER_MILLIS || !manager.areNotificationsEnabled()) return
        val id = open.day.toInt()
        val state = prefs.getString(KEY, null)?.let(::decode)?.takeIf { it.first == open.day }?.second
        if (!NapNotificationPolicy.due(state, now.toEpochMilli(), zone())) return
        val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.woke_question_channel), NotificationManager.IMPORTANCE_LOW)
        channel.setSound(null, null)
        channel.enableVibration(false)
        manager.createNotificationChannel(channel)
        if (manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE) return
        manager.notify(TAG, id, notification(open))
        prefs.edit { putString(KEY, encode(open.day, NapNotificationPolicy.posted(state, now.toEpochMilli(), zone()))) }
    }

    private fun cancel(manager: NotificationManager, id: Int) {
        manager.cancel(TAG, id)
        prefs.edit { remove(KEY) }
    }

    private fun notification(entry: WokeEntry) = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_stat_activity_recording)
        .setContentTitle(context.getString(R.string.woke_question_title))
        .setContentText(context.getString(R.string.woke_question_text))
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setSilent(true)
        .setOnlyAlertOnce(true)
        .setAutoCancel(false)
        .setContentIntent(context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        })
        .addAction(0, context.getString(R.string.nap_question_yes), answer(entry.day, true))
        .addAction(0, context.getString(R.string.nap_question_no), answer(entry.day, false))
        .build()

    private fun answer(day: Long, natural: Boolean): PendingIntent = PendingIntent.getBroadcast(
        context,
        day.toInt() * 2 + if (natural) 1 else 0,
        Intent(context, WokeAnswerReceiver::class.java).setAction(WokeAnswerReceiver.ACTION_ANSWER)
            .putExtra(WokeAnswerReceiver.EXTRA_DAY, day).putExtra(WokeAnswerReceiver.EXTRA_NATURAL, natural),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CHANNEL_ID = "woke_question"
        const val TAG = "woke_question"
        private const val PREFS = "woke_question_notifications"
        private const val KEY = "posted"
        private const val NOTIFY_AFTER_MILLIS = 45 * 60_000L

        private fun encode(day: Long, s: NapNotificationPolicy.State) = "$day,${s.lastPostedMillis},${s.day},${s.repostsOnDay}"

        private fun decode(text: String): Pair<Long, NapNotificationPolicy.State>? {
            val f = text.split(',')
            if (f.size != 4) return null
            return (f[0].toLongOrNull() ?: return null) to
                NapNotificationPolicy.State(f[1].toLongOrNull() ?: return null, f[2].toLongOrNull() ?: return null, f[3].toIntOrNull() ?: return null)
        }
    }
}

/** Yes or No on the question's notification: the answer goes to the store, the notification is taken down, the app stays closed. */
@AndroidEntryPoint
class WokeAnswerReceiver : BroadcastReceiver() {

    @Inject
    lateinit var store: WokeQuestionStore

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ANSWER) return
        val day = intent.getLongExtra(EXTRA_DAY, -1L)
        // A night that is gone (answered on the watch, or a newer wake-up) is not answered by a late tap.
        if (day >= 0L) store.answerDay(day, intent.getBooleanExtra(EXTRA_NATURAL, false), System.currentTimeMillis(), ZoneId.systemDefault())
        context.getSystemService(NotificationManager::class.java)?.cancel(WokeQuestionNotifier.TAG, day.toInt())
    }

    companion object {
        const val ACTION_ANSWER = "tech.mmarca.openwatch.devices.core.woke.ANSWER"
        const val EXTRA_DAY = "day"
        const val EXTRA_NATURAL = "natural"
    }
}
