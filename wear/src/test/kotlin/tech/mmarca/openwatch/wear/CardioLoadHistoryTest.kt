package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Test

class CardioLoadHistoryTest {

    @Test
    fun `the higher of two scores for a day stays`() {
        val history = CardioLoadHistory(null)
        history.merge(mapOf(100L to 40), today = 100)
        assertEquals(mapOf(100L to 40), history.merge(mapOf(100L to 30), today = 100))
        assertEquals(mapOf(100L to 55), history.merge(mapOf(100L to 55), today = 100))
    }

    @Test
    fun `days older than four weeks are dropped`() {
        val history = CardioLoadHistory(null)
        history.merge(mapOf(100L to 40), today = 100)
        assertEquals(mapOf(128L to 10), history.merge(mapOf(128L to 10, 99L to 5), today = 128))
    }
}
