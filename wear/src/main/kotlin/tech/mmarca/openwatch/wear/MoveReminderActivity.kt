package tech.mmarca.openwatch.wear

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffoldDefaults
import androidx.wear.compose.material3.Text

/**
 * The move reminder's screen ([MoveReminderMonitor]): "time to move" and the minutes sat, which opens over
 * the lock screen and goes away by itself once the wearer walks: it counts the steps the step detector
 * reports while it is open and closes after [STEPS_TO_CLOSE], or after [OPEN_MILLIS] if nothing comes. The
 * handler's clock stops while the watch sleeps, so the time is looked at again as the screen comes back. A tap
 * on the button closes it too, and "Pause for today" keeps the reminder quiet until midnight. Its
 * notification is only the way Android lets it open, so it is taken down as the screen shows. Left for
 * another screen it closes (no history), though the display going dark does not close it: the next reminder
 * replaces what is left of it with a new one ([pendingIntent]). The minutes it shows, sat and missing of the week's cardio, are the extras'.
 */
class MoveReminderActivity : ComponentActivity(), SensorEventListener {

    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable { finish() }
    private var steps = 0
    private val openedAt = SystemClock.elapsedRealtime()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getSystemService(NotificationManager::class.java)?.cancel(MoveReminderMonitor.NOTIFICATION_ID)
        val minutes = intent.getIntExtra(EXTRA_MINUTES, MoveReminder.SITTING_MINUTES)
        val missing = intent.getIntExtra(EXTRA_MISSING_MINUTES, 0)
        setContent {
            MaterialTheme {
                ReminderScreen(
                    minutes,
                    missing,
                    onDone = ::finish,
                    onPause = {
                        WearSettings.pauseMoveReminderUntil(this, MoveReminder.endOfDayMillis(System.currentTimeMillis()))
                        finish()
                    },
                )
            }
        }
        handler.postDelayed(timeout, OPEN_MILLIS)
        val sensors = getSystemService(SensorManager::class.java)
        sensors?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onResume() {
        super.onResume()
        if (SystemClock.elapsedRealtime() - openedAt >= OPEN_MILLIS) finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(timeout)
        getSystemService(SensorManager::class.java)?.unregisterListener(this)
        super.onDestroy()
    }

    override fun onSensorChanged(event: SensorEvent) {
        steps += event.values.size.coerceAtLeast(1)
        if (steps >= STEPS_TO_CLOSE) finish()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_MISSING_MINUTES = "missing_minutes"
        private const val STEPS_TO_CLOSE = 10
        private const val OPEN_MILLIS = 10 * 60_000L

        /** The intent that opens the screen: the notification's full-screen and tap intent. It clears the screen's own task, so a reminder never lands in an old one. */
        // The rule is about a second entry in the recents: this task is the screen's own and left out of them (the manifest).
        @SuppressLint("WearRecents")
        fun pendingIntent(context: Context, minutes: Int, missingMinutes: Int = 0): PendingIntent = PendingIntent.getActivity(
            context,
            MoveReminderMonitor.NOTIFICATION_ID,
            Intent(context, MoveReminderActivity::class.java).putExtra(EXTRA_MINUTES, minutes)
                .putExtra(EXTRA_MISSING_MINUTES, missingMinutes)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

@Composable
private fun ReminderScreen(minutes: Int, missingMinutes: Int, onDone: () -> Unit, onPause: () -> Unit) {
    val room = ScreenScaffoldDefaults.contentPadding
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
            // Centred while the rows fit; on a small screen or at a large font they scroll, clear of the screen's curve at both ends.
            .verticalScroll(rememberScrollState())
            .padding(top = room.calculateTopPadding(), bottom = room.calculateBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.move_reminder_title), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.move_reminder_body, minutes), textAlign = TextAlign.Center)
        if (missingMinutes > 0) {
            Text(
                pluralStringResource(R.plurals.move_reminder_cardio_missing, missingMinutes, missingMinutes),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        Button(onClick = onDone, label = { Text(stringResource(R.string.move_reminder_dismiss)) })
        Button(
            onClick = onPause,
            label = { Text(stringResource(R.string.move_reminder_pause_today)) },
            colors = ButtonDefaults.filledTonalButtonColors(),
        )
    }
}
