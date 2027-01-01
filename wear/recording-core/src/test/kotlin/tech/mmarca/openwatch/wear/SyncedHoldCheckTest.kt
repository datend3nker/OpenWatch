package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

class SyncedHoldCheckTest {
    private val minute = 60_000L

    /** 100 judged minutes: 1 to 100, of a hold that ended ten minutes later. */
    private fun judge(lost: Int, sparse: Int = 0): Boolean? {
        val rows = (1..100 - lost).map { row(it * minute, if (it <= sparse) WearLinkProtocol.FLAG_SPARSE else 0) }
        return SyncedHoldCheck.whole(0, 111 * minute, rows)
    }

    private fun row(at: Long, flags: Int) = WearLinkProtocol.SleepMinute(
        at, WearLinkProtocol.MinuteKind.entries.first(), 0, flags, 375, 0, null, null, 0,
        intArrayOf(0, 0, 0), intArrayOf(0, 0, 0), null, null, null,
    )

    @Test
    fun `more than one lost minute in twenty fails the hold, missing or sparse`() {
        assertEquals(true, judge(lost = 5))
        assertEquals(false, judge(lost = 6))
        assertEquals(false, judge(lost = 0, sparse = 6))
    }

    @Test
    fun `a short hold is not judged`() {
        assertNull(SyncedHoldCheck.whole(0, 70 * minute, emptyList()))
    }
}
