package tech.mmarca.openwatch.devices.core.naps

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.devices.core.naps.NapNotificationPolicy.State

class NapNotificationPolicyTest {
    private val zone = ZoneId.of("UTC")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2030, 1, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test fun `a first sight is posted at once, outside the quiet hours`() {
        assertTrue(NapNotificationPolicy.due(null, at(10, 15), zone))
        assertTrue(NapNotificationPolicy.due(null, at(10, 7), zone))
        assertTrue(NapNotificationPolicy.due(null, at(10, 21, 59), zone))
    }

    @Test fun `nothing between 22 and 7`() {
        for (hour in listOf(22, 23, 0, 3, 6)) assertFalse("hour $hour", NapNotificationPolicy.due(null, at(10, hour, 30), zone))
        assertFalse(NapNotificationPolicy.due(State(at(9, 12), 0, 0), at(10, 23), zone))
    }

    @Test fun `a repost waits three hours`() {
        val first = NapNotificationPolicy.posted(null, at(10, 8), zone)
        assertFalse(NapNotificationPolicy.due(first, at(10, 10, 59), zone))
        assertTrue(NapNotificationPolicy.due(first, at(10, 11), zone))
    }

    @Test fun `at most four reposts a day, and the count starts over the next day`() {
        var state = NapNotificationPolicy.posted(null, at(10, 7), zone)
        var posts = 0
        for (hour in 10..21 step 3) {
            if (NapNotificationPolicy.due(state, at(10, hour), zone)) {
                state = NapNotificationPolicy.posted(state, at(10, hour), zone)
                posts++
            }
        }
        assertEquals(4, posts)
        assertEquals(4, state.repostsOnDay)
        assertFalse(NapNotificationPolicy.due(state, at(10, 21, 59), zone))
        assertTrue(NapNotificationPolicy.due(state, at(11, 8), zone))
        assertEquals(1, NapNotificationPolicy.posted(state, at(11, 8), zone).repostsOnDay)
    }
}
