package tech.mmarca.openwatch.wear

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.robolectric.Shadows.shadowOf
import tech.mmarca.openwatch.wearlink.WearLinkEntry

/** When the morning's question for the night's rating comes, what holds it back, and that it asks once. */
@RunWith(AndroidJUnit4::class)
class SleepRatingPromptMonitorTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = MetricStore(app, name = null)
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val vibrator = shadowOf(app.getSystemService(VibratorManager::class.java).defaultVibrator)
    private val zone = ZoneId.systemDefault()

    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private var now = at(7, 23)
    private var holding = false
    private var workout = false
    private var screenTaken = false
    private var onScreenCheck: () -> Unit = {}
    private val monitor = SleepRatingPromptMonitor(
        app, store, DebugProtocol.of(app),
        settings = { WearSettings.read(app) },
        sleepHolding = { holding },
        workoutRunning = { workout },
        screenTaken = { screenTaken.also { onScreenCheck() } },
        clock = { now },
    )

    private val shown: Notification? get() = shadowOf(manager).getNotification(SleepRatingPromptMonitor.NOTIFICATION_ID)

    @Before
    fun fresh() {
        vibrator.setHasVibrator(true)
        app.getSharedPreferences("sleep_rating_prompt", 0).edit().clear().commit()
        WearSettings.write(app, WearSettings.read(app).copy(sleepRatingPrompt = true))
    }

    @After
    fun close() = store.close()

    /** Sleep held from 23:00 on the 7th, last seen held at 06:30 on the 8th, and the look at [lookAt]. */
    private fun nightThenLook(lookAt: Long) {
        holding = true
        now = at(7, 23)
        monitor.check()
        now = at(8, 6, 30)
        monitor.check()
        holding = false
        now = lookAt
        monitor.check()
    }

    @Test
    fun `after a night it asks once in the morning, with one soft pulse and a tap that opens the stepper`() {
        nightThenLook(at(8, 6, 41))
        assertNotNull(shown)
        assertTrue(vibrator.isVibrating)
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel("sleep_rating").importance)
        manager.cancelAll()
        now = at(8, 7)
        monitor.check()
        assertNull(shown)
    }

    @Test
    fun `it waits for the wearer to be up a while`() {
        nightThenLook(at(8, 6, 35))
        assertNull(shown)
        now = at(8, 6, 41)
        monitor.check()
        assertNotNull(shown)
    }

    @Test
    fun `a rating logged today, even in the quick log, means no question`() {
        EntryLog(store).log(WearLinkEntry.Type.SLEEP_RATING, 4.0, atMillis = at(8, 6, 35))
        nightThenLook(at(8, 6, 41))
        assertNull(shown)
    }

    @Test
    fun `switched off, it never asks`() {
        WearSettings.write(app, WearSettings.read(app).copy(sleepRatingPrompt = false))
        nightThenLook(at(8, 6, 41))
        assertNull(shown)
    }

    @Test
    fun `do not disturb, a workout or a call defer it, and nothing is recorded as asked`() {
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        nightThenLook(at(8, 6, 41))
        assertNull(shown)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        screenTaken = true
        now = at(8, 7)
        monitor.check()
        assertNull(shown)
        screenTaken = false
        workout = true
        monitor.check()
        assertNull(shown)
        workout = false
        monitor.check()
        assertNotNull(shown)
    }

    @Test
    fun `a watch put on again hours after it was taken off is no morning`() {
        holding = true
        now = at(7, 23)
        monitor.check()
        now = at(7, 23, 40)
        monitor.check()
        holding = false
        now = at(8, 7)
        monitor.check()
        assertNull(shown)
    }

    @Test
    fun `a nap by day is not rated`() {
        holding = true
        now = at(8, 8)
        monitor.check()
        now = at(8, 9, 30)
        monitor.check()
        holding = false
        now = at(8, 9, 45)
        monitor.check()
        assertFalse(shown != null)
    }

    @Test
    fun `a rating buried under hundreds of other entries today still means no question`() {
        for (i in 0 until 600) EntryLog(store).log(WearLinkEntry.Type.WATER, 250.0, atMillis = at(8, 0) + i * 1000L)
        EntryLog(store).log(WearLinkEntry.Type.SLEEP_RATING, 4.0, atMillis = at(8, 6, 35))
        for (i in 0 until 600) EntryLog(store).log(WearLinkEntry.Type.WATER, 250.0, atMillis = at(8, 6, 36) + i * 1000L)
        nightThenLook(at(8, 6, 41))
        assertNull(shown)
    }

    @Test
    fun `a recorder restart in the night keeps the night's prompt`() {
        holding = true
        now = at(7, 23)
        monitor.check()
        now = at(8, 4, 30)
        monitor.check()
        // The restart: the hold is found again ten minutes later and runs to the morning.
        holding = false
        now = at(8, 4, 31)
        monitor.check()
        holding = true
        now = at(8, 4, 40)
        monitor.check()
        now = at(8, 6, 30)
        monitor.check()
        holding = false
        now = at(8, 6, 41)
        monitor.check()
        assertNotNull(shown)
    }

    @Test
    fun `a rating logged while the prompt is being posted takes it down again`() {
        onScreenCheck = { EntryLog(store).log(WearLinkEntry.Type.SLEEP_RATING, 4.0, atMillis = at(8, 6, 40)) }
        nightThenLook(at(8, 6, 41))
        assertNull(shown)
    }

    @Test
    fun `switched off while the prompt is being posted takes it down again`() {
        onScreenCheck = { WearSettings.write(app, WearSettings.read(app).copy(sleepRatingPrompt = false)) }
        nightThenLook(at(8, 6, 41))
        assertNull(shown)
    }
}
