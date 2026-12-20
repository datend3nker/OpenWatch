package tech.mmarca.openwatch.wear

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import tech.mmarca.openwatch.wear.NapQuestion.Open
import tech.mmarca.openwatch.wearlink.WearLinkNapQuestions

/** The watch asks the phone's nap questions in a quiet notification each, once per prompt, and keeps what was answered. */
@RunWith(AndroidJUnit4::class)
class NapQuestionPromptTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val zone = ZoneId.systemDefault()
    private var now = LocalDateTime.of(2030, 1, 10, 15, 0).atZone(zone).toInstant().toEpochMilli()
    private val prompt get() = NapQuestionPrompt(app, { now }, { zone })

    private fun minute(offsetMinutes: Long) = now / 60_000 - offsetMinutes

    private fun question(endedAgo: Long, length: Long = 40) = WearLinkNapQuestions.Question(minute(endedAgo + length), minute(endedAgo))

    private fun ask(p: NapQuestionPrompt, rating: Boolean = false, workout: Boolean = false) =
        p.ask(manager, enabled = true, sleepHeld = false, workoutRunning = workout, ratingPending = rating, screenTaken = false)

    @Before
    fun fresh() {
        app.getSharedPreferences("nap_question_prompt", 0).edit().clear().commit()
        manager.cancelAll()
    }

    @Test fun `a question is shown with the times and Yes and No, without sound`() {
        val p = prompt
        assertTrue(p.set(WearLinkNapQuestions.format(listOf(question(120)))))
        ask(p)
        val shown = shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE)
        assertNotNull(shown)
        assertEquals(2, shown.actions.size)
        assertEquals(app.getString(R.string.nap_question_yes), shown.actions[0].title.toString())
        assertEquals(app.getString(R.string.nap_question_no), shown.actions[1].title.toString())
        assertEquals(android.app.NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel("nap_question")!!.importance)
    }

    @Test fun `two at most, one notification each, and not again within three hours`() {
        val p = prompt
        p.set(WearLinkNapQuestions.format(listOf(question(600), question(400), question(200))))
        ask(p)
        assertNotNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE))
        assertNotNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE + 1))
        manager.cancelAll()
        now += 60 * 60_000L
        ask(prompt)
        assertNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE))
        now += 2 * 60 * 60_000L + 1
        ask(prompt)
        assertNotNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE))
    }

    @Test fun `an answered question is not asked again, a no leaves the other`() {
        val a = question(600)
        val b = question(300)
        val p = prompt
        p.set(WearLinkNapQuestions.format(listOf(a, b)))
        p.answered(manager, Open(a.fromMillis, a.toMillis))
        now += 4 * 60 * 60_000L
        ask(prompt)
        val shown = shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE)
        assertNotNull(shown)
        assertNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE + 1))
    }

    @Test fun `the list from the phone replaces the old one, an empty list takes the questions away`() {
        val p = prompt
        p.set(WearLinkNapQuestions.format(listOf(question(120))))
        ask(p)
        assertNotNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE))
        assertTrue(p.set(WearLinkNapQuestions.NONE))
        assertNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE))
    }

    @Test fun `a value that is no list is refused and the old list stays`() {
        val p = prompt
        p.set(WearLinkNapQuestions.format(listOf(question(120))))
        assertFalse(p.set("garbage"))
        ask(p)
        assertNotNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE))
    }

    @Test fun `nothing while the rating waits or a workout runs`() {
        val p = prompt
        p.set(WearLinkNapQuestions.format(listOf(question(120))))
        ask(p, rating = true)
        ask(p, workout = true)
        assertNull(shadowOf(manager).getNotification(NapQuestionPrompt.NOTIFICATION_BASE))
    }
}
