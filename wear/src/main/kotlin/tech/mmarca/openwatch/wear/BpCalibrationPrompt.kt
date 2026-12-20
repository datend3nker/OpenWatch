package tech.mmarca.openwatch.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wearlink.WearLinkBpCalibration

/**
 * The watch's half of "start the cuff calibration from the phone" ([WearLinkBpCalibration]): a quiet notification, "Measure
 * the pulse wave? Then take your cuff reading", whose tap opens the "Pulse wave" measurement. Nothing is measured until the
 * wearer presses that measurement's start button there: the request only asks. A request is shown once (its minute is
 * kept), the phone taking it back removes the notification, and one left alone goes after [TIMEOUT_MILLIS]. Notification
 * id 11, channel `bp_calibration` (low importance: no sound, the pulse is the prompt's own).
 */
internal class BpCalibrationPrompt(private val context: Context) {
    private val state = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Takes the phone's [value]: a request is asked, [WearLinkBpCalibration.NONE] withdraws it. False, which the link
     * answers as a refusal, for a value that is neither, for a watch without the raw pulse signal (it never announces the
     * capability, so this is a stray) and while a workout runs ([workoutActive]): the app gives the workout the screen, so
     * a tap would not open the measurement and the phone must not say it was asked.
     */
    fun request(value: String, available: Boolean, workoutActive: Boolean = false): Boolean {
        if (!WearLinkBpCalibration.isValid(value)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return true
        val minute = WearLinkBpCalibration.parse(value)
        if (minute == null) {
            manager.cancel(NOTIFICATION_ID)
            return true
        }
        if (!available || workoutActive) return false
        if (minute == state.getLong(KEY_SHOWN_MINUTE, 0L)) return true
        // Asked, shown or not: a blocked channel is the wearer's answer here, and the phone still shows the request.
        state.edit { putLong(KEY_SHOWN_MINUTE, minute) }
        if (!manager.areNotificationsEnabled() || !makeChannel(manager)) return true
        Haptics.play(context, HapticCue.CHECK_IN)
        manager.notify(NOTIFICATION_ID, notification())
        return true
    }

    private fun makeChannel(manager: NotificationManager): Boolean {
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.bp_calibration_channel), NotificationManager.IMPORTANCE_LOW).apply { enableVibration(false) },
        )
        return manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            // A notification's activity intent starts a task of its own; no flag (WearRecents).
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, WearRoutes.measurement(SpotKind.PULSE_WAVE)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.bp_calibration_title))
            .setContentText(context.getString(R.string.bp_calibration_text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MILLIS)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "bp_calibration"
        private const val PREFS = "bp_calibration_prompt"
        private const val KEY_SHOWN_MINUTE = "shown_minute"

        // 7 is the sleep rating's, 8 and 9 the nap questions', 10 the wake-up question's.
        const val NOTIFICATION_ID = 11

        /** Left alone, the request is gone from the screen after this. */
        private const val TIMEOUT_MILLIS = 30 * 60_000L
    }
}
