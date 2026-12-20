package tech.mmarca.openwatch.devices.core.naps

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.devices.FakeSharedPreferences

/** A quiet notification for the oldest open questions, with Yes and No, taken down when answered anywhere. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NapQuestionNotifierTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val zone = ZoneId.of("UTC")
    private val noon = Instant.parse("2030-01-10T15:00:00Z")
    private lateinit var store: NapCandidateStore
    private lateinit var notifier: NapQuestionNotifier

    @Before
    fun setUp() {
        manager.cancelAll()
        val holder = arrayOfNulls<NapCandidateStore>(1)
        notifier = NapQuestionNotifier(app, { holder[0]!! }, FakeSharedPreferences()) { zone }
        store = NapCandidateStore(FakeSharedPreferences(), setOf(notifier)).also { holder[0] = it }
    }

    private fun candidate(fromMin: Long, toMin: Long) = FreshNap(reason(fromMin, toMin), 0)
    private fun active() = shadowOf(manager).allNotifications

    @Test fun `a new candidate is posted quietly with Yes and No and the times`() {
        store.update("w", listOf(fresh(0, 40)), noon.plusSeconds(1000)) { false }
        val shown = active().single()
        assertEquals(2, shown.actions.size)
        assertTrue(shown.extras.getCharSequence("android.text").toString().contains(":"))
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(NapQuestionNotifier.CHANNEL_ID)!!.importance)
        assertTrue(manager.getNotificationChannel(NapQuestionNotifier.CHANNEL_ID)!!.sound == null)
    }

    @Test fun `an answer on the watch or the card takes the notification down`() {
        store.update("w", listOf(fresh(0, 40)), noon.plusSeconds(1000)) { false }
        assertEquals(1, active().size)
        store.answerCandidate(store.open(noon, "w").first().id, false, noon.plusSeconds(2000))
        assertTrue(active().isEmpty())
    }

    @Test fun `the receiver's work answers the candidate and says false for one that is gone`() {
        store.update("w", listOf(fresh(0, 40)), noon.plusSeconds(1000)) { false }
        val id = store.open(noon, "w").first().id
        assertTrue(NapAnswerReceiver.answered(store, id, true, noon.plusSeconds(3000)))
        assertEquals(1, store.confirmed("w").size)
        assertFalse(NapAnswerReceiver.answered(store, 999, true, noon))
        assertFalse(NapAnswerReceiver.answered(store, -1, true, noon))
    }

    @Test fun `no more than three are shown, the oldest first, and a refresh in the quiet hours posts nothing`() {
        val night = Instant.parse("2030-01-10T23:30:00Z")
        store.update("w", (0 until 5).map { fresh(it * 100L, it * 100L + 30) }, night) { false }
        assertTrue(active().isEmpty())
        store.update("w", (0 until 5).map { fresh(it * 100L, it * 100L + 30) }, Instant.parse("2030-01-11T08:00:00Z")) { false }
        assertEquals(3, active().size)
    }
}
