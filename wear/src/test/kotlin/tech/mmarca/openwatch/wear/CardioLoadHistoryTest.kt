package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class CardioLoadHistoryTest {

    private val history = CardioLoadHistory(null)

    @Test
    fun `a day that is over shows the phone's score, higher or lower`() {
        history.merge(mapOf(100L to 40, 101L to 40), today = 102)
        history.phone(100, 30)
        history.phone(101, 55)
        assertEquals(mapOf(100L to 30, 101L to 55), history.merge(emptyMap(), today = 102))
    }

    @Test
    fun `today shows the higher of the two`() {
        history.phone(100, 30)
        assertEquals(mapOf(100L to 45), history.merge(mapOf(100L to 45), today = 100))
        history.phone(100, 60)
        assertEquals(mapOf(100L to 60), history.merge(emptyMap(), today = 100))
    }

    @Test
    fun `days older than four weeks are dropped`() {
        history.phone(99, 5)
        history.merge(mapOf(100L to 40), today = 100)
        assertEquals(mapOf(128L to 10), history.merge(mapOf(128L to 10), today = 128))
    }
}
