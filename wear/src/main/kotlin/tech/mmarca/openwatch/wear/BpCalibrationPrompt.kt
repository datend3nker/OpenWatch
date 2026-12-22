package tech.mmarca.openwatch.wear

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.core.content.edit
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wearlink.WearLinkBpCalibration

/**
 * The watch's half of "start the cuff calibration from the phone" ([WearLinkBpCalibration]): it brings the wearer to the
 * "Pulse wave" measurement, "Measure the pulse wave? Then take your cuff reading". Nothing is measured until the wearer
 * presses that measurement's start button there: the request only opens the screen.
 *
 * Android allows an activity start from the background only to an app with a window on screen. So: with the watch app on
 * screen ([appVisible]) the measurement opens at once; otherwise a notification whose full-screen intent opens it (the
 * display is woken first, for a few seconds, as the move reminder does, since a full-screen intent does not start over a
 * dark display). Where full-screen intents are not granted (Android 14 and later, the wearer's special access), or the
 * watch is in Do not disturb or a spot measurement runs (which a new screen would end), the same notification stays a heads-up and its tap opens the measurement. A request is shown
 * once (its minute is kept; a wearer who blocked the notifications gets no screen either, not even with the app on screen, and the phone still shows the request), the phone taking it back removes the notification, and one left alone goes after
 * [TIMEOUT_MILLIS]. Notification id 11, channel `bp_calibration_open` (high importance for the full-screen intent, no
 * sound: the buzz is [HapticCue.CHECK_IN]).
 *
 * Source: a cuffless estimate needs calibration against a cuff (Lee et al., Clin Hypertens 2021;27:4,
 * doi:10.1186/s40885-020-00158-8); a validation needs the ESH tests (Stergiou et al., J Hypertens 2023;41:2074,
 * doi:10.1097/HJH.0000000000003483). App heuristic: no published source for [TIMEOUT_MILLIS].
 */
internal class BpCalibrationPrompt(
    private val context: Context,
    /** True while the watch app is on screen ([WearGraph.interactive]). */
    private val appVisible: () -> Boolean = { false },
    /** True while a spot measurement runs: opening another screen would end it, so the request only asks by a heads-up. */
    private val measuring: () -> Boolean = { false },
) {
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
        val busy = measuring()
        if (!busy && appVisible() && openNow()) {
            manager.cancel(NOTIFICATION_ID)
            return true
        }
        val builder = notification()
        if (!busy && !manager.isDoNotDisturbOn) {
            if (context.getSystemService(PowerManager::class.java)?.isInteractive != true) wakeDisplay()
            builder.setFullScreenIntent(openIntent(), true)
        }
        manager.notify(NOTIFICATION_ID, builder.build())
        return true
    }

    /** The measurement's screen, started from the running app; false when Android refused it (the notification then asks). */
    private fun openNow(): Boolean = try {
        // The pending intent starts its task as a notification's does (no flag, WearRecents).
        openIntent().send()
        true
    } catch (_: PendingIntent.CanceledException) {
        false
    }

    @Suppress("DEPRECATION")
    private fun wakeDisplay() {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, WAKE_LOCK_TAG)
            .acquire(WAKE_MILLIS)
    }

    private fun makeChannel(manager: NotificationManager): Boolean {
        // A wearer who blocked the first channel keeps the answer.
        val blocked = manager.getNotificationChannel(OLD_CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        val importance = if (blocked) NotificationManager.IMPORTANCE_NONE else NotificationManager.IMPORTANCE_HIGH
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.bp_calibration_channel), importance).apply {
                enableVibration(false)
                setSound(null, null)
            },
        )
        manager.deleteNotificationChannel(OLD_CHANNEL_ID)
        return manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun measurementIntent(): Intent =
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_ROUTE, WearRoutes.measurement(SpotKind.PULSE_WAVE))

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        NOTIFICATION_ID,
        // A notification's activity intent starts a task of its own; no flag (WearRecents).
        measurementIntent(),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notification(): Notification.Builder {
        val open = openIntent()
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(R.string.bp_calibration_title))
            .setContentText(context.getString(R.string.bp_calibration_text))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(TIMEOUT_MILLIS)
    }

    companion object {
        private const val CHANNEL_ID = "bp_calibration_open"

        /** The first version's channel was a low one, and Android keeps a channel's importance. */
        private const val OLD_CHANNEL_ID = "bp_calibration"
        private const val WAKE_LOCK_TAG = "openwatch:bp-calibration"
        private const val WAKE_MILLIS = 5_000L
        private const val PREFS = "bp_calibration_prompt"
        private const val KEY_SHOWN_MINUTE = "shown_minute"

        // 7 is the sleep rating's, 8 and 9 the nap questions', 10 the wake-up question's.
        const val NOTIFICATION_ID = 11

        /** Left alone, the request is gone from the screen after this. */
        private const val TIMEOUT_MILLIS = 30 * 60_000L
    }
}
