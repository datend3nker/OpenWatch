package tech.mmarca.openwatch.wear

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import tech.mmarca.openwatch.wearlink.WearLinkFasting
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/** The watch keeps the phone's fasting plan and the wearer's taps, and buzzes the plan's reminders. */
@RunWith(AndroidJUnit4::class)
class FastingWatchTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alarms = app.getSystemService(AlarmManager::class.java)
    private val hour = 3_600_000L
    private var now = 1_900_000_000_000L
    private val store get() = FastingStore(FastingStore.preferences(app), { now }, { "id$now" })

    private val plan = WearLinkFasting.Plan(
        windows = listOf(WearLinkFasting.Window(1_900_000_000_000L - hour, 1_900_000_000_000L + 15 * hour)),
        label = "16:8",
        mealMillis = listOf(1_900_000_000_000L + 16 * hour),
        drinkMillis = listOf(1_900_000_000_000L + hour),
    )

    private fun give(store: FastingStore, plan: WearLinkFasting.Plan) =
        WearLinkFasting.planParts(plan).map { store.request("AA", it) }

    @Before
    fun fresh() {
        app.getSharedPreferences("fasting", 0).edit().clear().commit()
        app.getSharedPreferences("fasting_reminders", 0).edit().clear().commit()
        manager.cancelAll()
    }

    @Test
    fun `a plan and a tap survive a restart, and the tap waits for the phone's answer`() {
        val first = store
        assertTrue(give(first, plan).all { it == listOf(WearLinkFasting.OK) })
        assertTrue(first.act(WearLinkFasting.Action.BREAK))

        val events = store.request("AA", WearLinkFasting.Request.Events)!!
        assertEquals(listOf("FE id$now B $now", WearLinkProtocol.formatEnd(1, false)), events)

        store.request("AA", WearLinkFasting.Request.Ack(listOf("id$now")))
        assertEquals(listOf(WearLinkProtocol.formatEnd(0, false)), store.request("AA", WearLinkFasting.Request.Events))
    }

    @Test
    fun `the next reminder has the alarm, and a due one buzzes once`() {
        val store = store
        give(store, plan)
        val reminders = FastingReminders(app, { store.state.value }, { now })
        reminders.arm()
        assertEquals(now + hour, shadowOf(alarms).nextScheduledAlarm!!.triggerAtMs)

        now += hour
        reminders.fire()
        assertNotNull(shadowOf(manager).getNotification(FastingReminders.DRINK_NOTIFICATION_ID))
        manager.cancelAll()
        reminders.fire()
        assertNull(shadowOf(manager).getNotification(FastingReminders.DRINK_NOTIFICATION_ID))
    }

    @Test
    fun `a reminder long past is dropped, and a stopped timer has none`() {
        val store = store
        give(store, plan)
        now += 3 * hour
        FastingReminders(app, { store.state.value }, { now }).fire()
        assertNull(shadowOf(manager).getNotification(FastingReminders.DRINK_NOTIFICATION_ID))

        store.act(WearLinkFasting.Action.STOP)
        val reminders = FastingReminders(app, { store.state.value }, { now })
        reminders.arm()
        assertNull(shadowOf(alarms).peekNextScheduledAlarm())
    }
}
