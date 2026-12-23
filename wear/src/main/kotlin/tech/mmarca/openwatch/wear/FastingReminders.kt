package tech.mmarca.openwatch.wear

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.edit

/**
 * The plan's meal and water reminders, as notifications that buzz. One alarm is set for the next
 * one, which wakes the watch without the phone; no service and no exact-alarm permission, so in
 * deep idle it may come a few minutes late. A reminder more than [LATE_MILLIS] late is dropped, as
 * is a meal reminder that falls into a running fast (the wearer started one on the watch).
 */
internal class FastingReminders(
    private val context: Context,
    private val state: () -> FastingState,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /** Sets the alarm for the next reminder, or cancels it where there is none. Off the main thread. */
    @Synchronized
    fun arm() {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val next = FastingTimer.reminders(state(), after()).firstOrNull()
        if (next == null) {
            alarms.cancel(alarm())
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(next.first, clock()), alarm())
        }
    }

    /** Shows what is due, and sets the next alarm. Off the main thread. */
    @Synchronized
    fun fire() {
        val now = clock()
        val current = state()
        val due = FastingTimer.reminders(current, after()).takeWhile { it.first <= now + EARLY_MILLIS }
        if (due.isNotEmpty()) {
            prefs.edit { putLong(KEY_THROUGH, due.last().first) }
            // One of each kind: of several missed ones only the newest is worth a buzz.
            due.associateBy { it.second }.values
                .filterNot { (at, kind) -> kind == FastingTimer.Reminder.MEAL && FastingTimer.view(current, at) is FastingView.Fasting }
                .forEach { show(it.second) }
        }
        arm()
    }

    private fun after(): Long = maxOf(prefs.getLong(KEY_THROUGH, 0L), clock() - LATE_MILLIS)

    private fun alarm(): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, FastingReminderReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun show(kind: FastingTimer.Reminder) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.fasting_channel), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { enableVibration(true) },
        )
        val meal = kind == FastingTimer.Reminder.MEAL
        val id = if (meal) MEAL_NOTIFICATION_ID else DRINK_NOTIFICATION_ID
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, WearRoutes.FASTING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        manager.notify(
            id,
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(context.getString(if (meal) R.string.fasting_meal_title else R.string.fasting_drink_title))
                .setContentText(context.getString(if (meal) R.string.fasting_meal_text else R.string.fasting_drink_text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(TIMEOUT_MILLIS)
                .build(),
        )
    }

    companion object {
        private const val PREFS = "fasting_reminders"
        private const val KEY_THROUGH = "through"
        const val CHANNEL_ID = "fasting"

        // 12 and 13; the ids below are the other notifications'.
        const val MEAL_NOTIFICATION_ID = 12
        const val DRINK_NOTIFICATION_ID = 13

        private const val EARLY_MILLIS = 60_000L
        private const val LATE_MILLIS = 30 * 60_000L
        private const val TIMEOUT_MILLIS = 2 * 60 * 60_000L
    }
}

/** The fasting reminder's alarm. */
class FastingReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = context.wearGraph
        val pending = goAsync()
        Thread({
            try {
                graph.fastingReminders.fire()
            } finally {
                pending.finish()
            }
        }, "FastingReminder").start()
    }
}
