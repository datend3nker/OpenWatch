package tech.mmarca.openwatch.devices.huawei

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HuaweiLogTest {

    @Test
    fun `the log keeps the newest lines, says what came after a mark, and masks an address`() {
        val mark = HuaweiLog.mark()
        HuaweiLog.log("connect attempt 1 failed (device AA:BB:CC:DD:EE:0F gone)")
        HuaweiLog.log("in: 07/0b (12)")

        val since = HuaweiLog.lines(since = mark, zone = ZoneOffset.UTC)

        assertEquals(2, since.size)
        assertTrue(since[0], since[0].endsWith(" connect attempt 1 failed (device [address] gone)"))
        assertTrue(since[1], since[1].matches(Regex("""\d\d-\d\d \d\d:\d\d:\d\d\.\d{3} in: 07/0b \(12\)""")))

        repeat(HuaweiLog.CAPACITY) { HuaweiLog.log("line $it") }
        val kept = HuaweiLog.lines()
        assertEquals(HuaweiLog.CAPACITY, kept.size)
        assertTrue(kept.first().endsWith(" line 0"))
        assertTrue(HuaweiLog.lines(since = HuaweiLog.mark()).isEmpty())
    }
}
