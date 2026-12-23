package tech.mmarca.openwatch.features.watches

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncDetailsReportTest {

    @Test
    fun `a report names the app, the Android level and its subject, then the lines, oldest first`() {
        assertEquals(
            "OpenWatch 1.2.3, Android API 36, Huawei sync details\nsync start: requested\nsync done",
            syncDetailsReport("Huawei sync details", "1.2.3", listOf("sync start: requested", "sync done"), sdk = 36),
        )
        assertNull(syncDetailsReport("Huawei sync details", "1.2.3", emptyList(), sdk = 36))
    }

    @Test
    fun `a report too long for one share keeps the newest lines and says how many were left out`() {
        val lines = (1..10).map { "line $it" }

        val report = syncDetailsReport("Garmin sync details", "1", lines, sdk = 36, maxChars = 64)

        assertEquals("OpenWatch 1, Android API 36, Garmin sync details\n(8 older line(s) left out)\nline 9\nline 10", report)
    }
}
