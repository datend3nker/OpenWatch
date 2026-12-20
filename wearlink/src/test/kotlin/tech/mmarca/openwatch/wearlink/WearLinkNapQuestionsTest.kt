package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkNapQuestions.Question

class WearLinkNapQuestionsTest {
    private val a = Question(29_000_000, 29_000_040)
    private val b = Question(29_000_300, 29_000_345)

    @Test fun `the questions round trip, and the preference value is a legal token`() {
        val value = WearLinkNapQuestions.format(listOf(a, b))
        assertEquals(listOf(a, b), WearLinkNapQuestions.parse(value))
        val request = WearLinkProtocol.parseRequest("SET_PREF ${WearLinkNapQuestions.KEY} $value")
        assertEquals(WearLinkProtocol.Request.SetPreference(WearLinkNapQuestions.KEY, value), request)
    }

    @Test fun `none is zero, and at most four go`() {
        assertEquals("0", WearLinkNapQuestions.format(emptyList()))
        assertEquals(emptyList<Question>(), WearLinkNapQuestions.parse("0"))
        val six = (0 until 6).map { Question(29_000_000L + it * 100, 29_000_030L + it * 100) }
        assertEquals(4, WearLinkNapQuestions.parse(WearLinkNapQuestions.format(six))!!.size)
    }

    @Test fun `a bad value is refused`() {
        assertNull(WearLinkNapQuestions.parse("29000000"))
        assertNull(WearLinkNapQuestions.parse("29000000_29000001"))
        assertNull(WearLinkNapQuestions.parse("x_y"))
        assertNull(WearLinkNapQuestions.parse("29000100_29000000"))
        assertNull(WearLinkNapQuestions.parse("-1_5"))
    }

    private val answeredAt = (29_000_040L + 7) * 60_000L + 123

    @Test fun `an answer round trips through the entry line, yes and no, whatever the time of the answer`() {
        for (slept in listOf(true, false)) {
            val entry = WearLinkNapQuestions.answer(a, slept, answeredAt)!!
            assertEquals(answeredAt, entry.epochMillis)
            val parsed = WearLinkEntries.parse(WearLinkEntries.format(entry))!!
            assertEquals(a to slept, WearLinkNapQuestions.answered(parsed))
        }
    }

    @Test fun `an answer made seconds after the minute still reads the same span`() {
        val entry = WearLinkNapQuestions.answer(a, true, answeredAt)!!
        val shifted = entry.copy(epochMillis = entry.epochMillis + 900)
        assertEquals(a to true, WearLinkNapQuestions.answered(shifted))
    }

    @Test fun `a question from the future or from long ago has no answer`() {
        assertNull(WearLinkNapQuestions.answer(a, true, a.fromMillis - 120_000))
        assertNull(WearLinkNapQuestions.answer(a, true, a.fromMillis + (WearLinkNapQuestions.MAX_AGO_MINUTES + 1) * 60_000))
    }

    @Test fun `an answer with a bad value or length is not an entry, and other entries are no answer`() {
        assertNull(WearLinkEntries.parse("LG 1750000000000 napanswer 1500 40000 h"))
        assertNull(WearLinkEntries.parse("LG 1750000000000 napanswer 1000 - h"))
        assertNull(WearLinkEntries.parse("LG 1750000000000 napanswer 1000 500 h"))
        assertNull(WearLinkEntries.parse("LG 1750000000000 napanswer 99999000 40000 h"))
        assertNull(WearLinkNapQuestions.answered(WearLinkEntry.of(1_750_000_000_000, WearLinkEntry.Type.WATER, 250.0)))
    }

    @Test fun `a phone that does not know the type drops the line, an old line still parses`() {
        // What an old phone does with the new type: its token is unknown there, so the line is no entry.
        assertNull(WearLinkEntries.parse("LG 1750000000000 unheardof 1000 40000 h"))
        assertEquals(WearLinkEntry.Type.WATER, WearLinkEntries.parse("LG 1750000000000 water 250000 - h")!!.type)
    }
}
