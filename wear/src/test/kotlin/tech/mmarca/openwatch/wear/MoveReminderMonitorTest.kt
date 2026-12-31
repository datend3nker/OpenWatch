package tech.mmarca.openwatch.wear

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.os.PowerManager
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSystemClock
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/** When the reminder to move comes and when it waits, what the wearer's switches leave of it, and how long its screen stays. */
@RunWith(AndroidJUnit4::class)
class MoveReminderMonitorTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = MetricStore(app, name = null)
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val vibrator = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator)

    private val sittingFrom = LocalDateTime.of(2026, 11, 10, 10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private var now = sittingFrom
    private var stepsRecorded = true
    private var screenTaken = false
    private val monitor = MoveReminderMonitor(
        app, store, DebugProtocol.of(app),
        settings = { WearSettings.read(app) },
        sleepHolding = { false },
        workoutRunning = { false },
        stepsRecorded = { stepsRecorded },
        screenTaken = { screenTaken },
        clock = { now },
    )

    private val shown: Notification? get() = shadowOf(manager).getNotification(MoveReminderMonitor.NOTIFICATION_ID)

    @Before
    fun displayOff() {
        vibrator.setHasVibrator(true)
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        ShadowPowerManager.clearWakeLocks()
    }

    @After
    fun close() = store.close()

    /** Worn and still from [sittingFrom] for [minutes], and now half a minute after the last. */
    private fun sit(minutes: Int) {
        store.putAll(WearMetrics.SLEEP_MINUTES, List(minutes) { still(sittingFrom + it * 60_000L) })
        now = sittingFrom + minutes * 60_000L + 30_000L
    }

    private fun still(at: Long) = WearLinkProtocol.SleepMinute(
        epochMillis = at, kind = WearLinkProtocol.MinuteKind.RAW, offsetSeconds = 0, flags = 0, sampleCount = 1_500, movement10 = 0,
        bpm = 60, heartRateSd10 = 10, heartRateSamples = 6, meanMilliG = intArrayOf(0, 0, 1_000), sdMilliG = intArrayOf(1, 1, 1),
        zAngleMin = 0, zAngleMax = 0, zAngleDelta10 = 0,
    )

    @Test
    fun `a sitting hour buzzes, wakes the display and opens the screen`() {
        sit(52)

        monitor.check()

        assertTrue(vibrator.isVibrating)
        assertNotNull(ShadowPowerManager.getLatestWakeLock())
        assertNotNull(shown?.fullScreenIntent)
    }

    @Test
    fun `after a day's cardio the same hour is no longer too long, and the card says what the week lacks`() {
        WearSettings.update(app) { it.copy(maxHeartRate = 180, restingHeartRate = 60) }
        sit(52)
        // Twenty vigorous minutes earlier that morning: 40 intensity minutes.
        store.putAll(WearMetrics.HEART_RATE, List(121) { WearLinkProtocol.HeartRateSample(sittingFrom - 3_600_000L + it * 10_000L, 140) })

        monitor.check()
        assertNull(shown)

        sit(102)
        monitor.check()

        assertEquals("100 min of sitting. Get up and walk a little. 110 cardio min to go this week.", shown?.extras?.getString(Notification.EXTRA_TEXT))
    }

    @Test
    fun `do not disturb leaves a silent notification, on a dark display`() {
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        sit(52)

        monitor.check()

        assertFalse(vibrator.isVibrating)
        assertNull(ShadowPowerManager.getLatestWakeLock())
        assertNotNull(shown)
        assertNull(shown?.fullScreenIntent)
    }

    @Test
    fun `without notifications there is no buzz either`() {
        shadowOf(manager).setNotificationsEnabled(false)

        monitor.remind()

        assertFalse(vibrator.isVibrating)
        assertNull(shown)
    }

    @Test
    fun `the channel of the first version, blocked, stays blocked in the new one`() {
        manager.createNotificationChannel(NotificationChannel("move_reminder", "Move", NotificationManager.IMPORTANCE_NONE))

        // The second time the old channel is gone, and the new one remembers.
        repeat(2) { monitor.remind() }

        assertFalse(vibrator.isVibrating)
        assertNull(shown)
    }

    @Test
    fun `a ringing call or a measurement holds the reminder back until it is over`() {
        sit(52)
        screenTaken = true
        monitor.check()
        assertNull(shown)

        screenTaken = false
        monitor.check()
        assertNotNull(shown)
    }

    @Test
    fun `without recorded steps nobody is told to have been sitting, and the count starts once they are`() {
        sit(52)
        stepsRecorded = false
        monitor.check()

        stepsRecorded = true
        monitor.check()

        assertNull(shown)
        assertFalse(vibrator.isVibrating)
    }

    @Test
    fun `the screen is gone after its ten minutes, the watch's sleep counted`() {
        val screen = Robolectric.buildActivity(MoveReminderActivity::class.java).setup()
        screen.pause().stop()
        // Deep sleep: the elapsed time goes on, the handler's clock does not.
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(9))
        screen.restart().resume()
        assertFalse(screen.get().isFinishing)

        screen.pause().stop()
        ShadowSystemClock.simulateDeepSleep(Duration.ofMinutes(2))
        screen.restart().resume()
        assertTrue(screen.get().isFinishing)
    }

    @Test
    fun `a reminder replaces what is left of the last one's screen`() {
        val intent = shadowOf(MoveReminderActivity.pendingIntent(app, MoveReminder.SITTING_MINUTES)).savedIntent
        val replaces = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        assertEquals(replaces, intent.flags and replaces)
    }
}
