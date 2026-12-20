package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkWokeQuestion.Answer

class WearLinkWokeQuestionTest {
    private val wake = 1_800_000_000_000L
    private val minute = 60_000L

    @Test fun `an answer round trips through the entry line, whoever settled it and whatever the time`() {
        for (natural in listOf(true, false)) for (automatic in listOf(true, false)) {
            val entry = WearLinkWokeQuestion.answer(wake, natural, wake + 42 * minute + 123, automatic)!!
            val parsed = WearLinkEntries.parse(WearLinkEntries.format(entry))!!
            assertEquals(Answer(wake / minute, natural, automatic), WearLinkWokeQuestion.answered(parsed))
        }
    }

    @Test fun `an answer at the very minute of the wake-up is valid`() {
        val entry = WearLinkWokeQuestion.answer(wake, false, wake)!!
        assertEquals(Answer(wake / minute, false, false), WearLinkWokeQuestion.answered(entry))
    }

    @Test fun `an answer to a wake-up in the future or too long ago is none`() {
        assertNull(WearLinkWokeQuestion.answer(wake, true, wake - 2 * minute))
        assertNull(WearLinkWokeQuestion.answer(wake, true, wake + (WearLinkWokeQuestion.MAX_AGO_MINUTES + 1) * minute))
        assertEquals(true, WearLinkWokeQuestion.answer(wake, true, wake + WearLinkWokeQuestion.MAX_AGO_MINUTES * minute) != null)
    }

    @Test fun `a line with a second value or an impossible number is not an answer`() {
        val entry = WearLinkWokeQuestion.answer(wake, true, wake + minute)!!
        assertNull(WearLinkEntries.parse(WearLinkEntries.format(entry.copy(second1000 = 5_000L))))
        assertNull(WearLinkEntries.parse(WearLinkEntries.format(entry.copy(value1000 = 1_500L))))
        assertNull(WearLinkEntries.parse(WearLinkEntries.format(entry.copy(value1000 = (WearLinkWokeQuestion.MAX_AGO_MINUTES * 4 + 5) * 1_000L))))
    }

    @Test fun `the answered days round trip and are a legal preference token`() {
        val value = WearLinkWokeQuestion.format(listOf(20_807L, 20_806L))
        assertEquals(listOf(20_807L, 20_806L), WearLinkWokeQuestion.parse(value))
        assertEquals(
            WearLinkProtocol.Request.SetPreference(WearLinkWokeQuestion.KEY, value),
            WearLinkProtocol.parseRequest("SET_PREF ${WearLinkWokeQuestion.KEY} $value"),
        )
        assertEquals("0", WearLinkWokeQuestion.format(emptyList()))
        assertEquals(emptyList<Long>(), WearLinkWokeQuestion.parse("0"))
        assertEquals(4, WearLinkWokeQuestion.parse(WearLinkWokeQuestion.format((1L..9L).toList()))!!.size)
        assertNull(WearLinkWokeQuestion.parse("x"))
        assertNull(WearLinkWokeQuestion.parse("1_2_3_4_5"))
        assertNull(WearLinkWokeQuestion.parse("-3"))
    }

    private val ring = wake - 5 * minute

    @Test fun `an alarm that rang just before the wake-up and was seen set right before proves it`() {
        assertTrue(WearLinkWokeQuestion.alarmProof(wake, listOf((ring - 20 * minute) to ring)))
        assertTrue(WearLinkWokeQuestion.alarmProof(wake, listOf((ring - 20 * minute) to ring, (ring + 10 * minute) to null)))
    }

    @Test fun `an alarm switched off before it rang, seen too long ago or ringing after the wake-up proves nothing`() {
        // The last look before the ring showed another alarm, or none.
        assertFalse(WearLinkWokeQuestion.alarmProof(wake, listOf((ring - 40 * minute) to ring, (ring - 5 * minute) to null)))
        // Looked at too long before the ring.
        assertFalse(WearLinkWokeQuestion.alarmProof(wake, listOf((ring - 2 * 60 * minute) to ring)))
        // Rings 30 minutes after the wearer was up: they woke by themselves.
        assertFalse(WearLinkWokeQuestion.alarmProof(wake, listOf((wake - 10 * minute) to wake + 30 * minute)))
        // Rang 40 minutes before: no longer the reason of this wake-up.
        assertFalse(WearLinkWokeQuestion.alarmProof(wake, listOf((wake - 60 * minute) to wake - 40 * minute)))
        assertFalse(WearLinkWokeQuestion.alarmProof(wake, emptyList()))
    }
}
