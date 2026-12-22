package tech.mmarca.openwatch.wear

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import tech.mmarca.openwatch.wearlink.WearLinkBpCalibration

/** The phone's request for a pulse-wave window is a quiet notification, shown once, that only opens the measurement. */
@RunWith(AndroidJUnit4::class)
class BpCalibrationPromptTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private var visible = false
    private var measuring = false
    private val prompt get() = BpCalibrationPrompt(app, appVisible = { visible }, measuring = { measuring })
    private val shown get() = shadowOf(manager).getNotification(BpCalibrationPrompt.NOTIFICATION_ID)

    @Before
    fun fresh() {
        app.getSharedPreferences("bp_calibration_prompt", 0).edit().clear().commit()
        manager.cancelAll()
        visible = false
        measuring = false
    }

    @Test fun `a request asks with a tap that opens the measurement and nothing more`() {
        assertTrue(prompt.request(WearLinkBpCalibration.format(1_900_000_000_000L), available = true))
        val n = checkNotNull(shown)
        assertEquals(app.getString(R.string.bp_calibration_title), n.extras.getString("android.title"))
        assertEquals(0, n.actions?.size ?: 0)
        assertNotNull(n.contentIntent)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel("bp_calibration_open")!!.importance)
        assertNotNull(n.fullScreenIntent)
    }

    @Test fun `the same request is shown once, a newer one again`() {
        val value = WearLinkBpCalibration.format(1_900_000_000_000L)
        prompt.request(value, available = true)
        manager.cancelAll()
        prompt.request(value, available = true)
        assertNull(shown)
        prompt.request(WearLinkBpCalibration.format(1_900_000_600_000L), available = true)
        assertNotNull(shown)
    }

    @Test fun `taking the request back removes the notification`() {
        prompt.request(WearLinkBpCalibration.format(1_900_000_000_000L), available = true)
        assertTrue(prompt.request(WearLinkBpCalibration.NONE, available = true))
        assertNull(shown)
    }

    @Test fun `a value that is no request, or a watch without the sensor, is refused`() {
        assertFalse(prompt.request("x", available = true))
        assertFalse(prompt.request(WearLinkBpCalibration.format(1_900_000_000_000L), available = false))
        assertNull(shown)
    }

    @Test fun `a workout keeps the screen, so the request is refused and nothing is shown`() {
        assertFalse(prompt.request(WearLinkBpCalibration.format(1_900_000_000_000L), available = true, workoutActive = true))
        assertNull(shown)
    }

    @Test fun `with the app on screen the measurement opens at once and no notification stays`() {
        visible = true
        assertTrue(prompt.request(WearLinkBpCalibration.format(1_900_000_000_000L), available = true))
        val started = shadowOf(app).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component!!.className)
        assertEquals(WearRoutes.measurement(SpotKind.PULSE_WAVE), started.getStringExtra(MainActivity.EXTRA_ROUTE))
        assertNull(shown)
    }

    @Test fun `a running spot measurement is not ended, the request is a heads-up only`() {
        visible = true
        measuring = true
        assertTrue(prompt.request(WearLinkBpCalibration.format(1_900_000_000_000L), available = true))
        assertNull(shadowOf(app).nextStartedActivity)
        val n = checkNotNull(shown)
        assertNull(n.fullScreenIntent)
        assertNotNull(n.contentIntent)
    }

    @Test fun `in Do not disturb the notification is a heads-up without a full-screen intent`() {
        shadowOf(manager).setNotificationPolicyAccessGranted(true)
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        prompt.request(WearLinkBpCalibration.format(1_900_000_000_000L), available = true)
        val n = checkNotNull(shown)
        assertNull(n.fullScreenIntent)
        assertNotNull(n.contentIntent)
    }

    @Test fun `the request never starts the measurement itself`() {
        prompt.request(WearLinkBpCalibration.format(1_900_000_000_000L), available = true)
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
