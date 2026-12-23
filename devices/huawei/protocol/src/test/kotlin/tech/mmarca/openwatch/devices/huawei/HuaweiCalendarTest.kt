package tech.mmarca.openwatch.devices.huawei

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's calendar on the band's calendar app: whole, then by its changes, and cleared first where the band kept a list. */
class HuaweiCalendarTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")
    private val events = listOf(
        HuaweiCalendarEvent(1, 1_766_000_000_000, 1_766_003_600_000, allDay = false, title = "Dentist", location = "Main St"),
        HuaweiCalendarEvent(2, 1_766_100_000_000, 1_766_103_600_000, allDay = false, title = "Call"),
        HuaweiCalendarEvent(3, 1_766_200_000_000, 1_766_203_600_000, allDay = false, title = "Gym"),
    )

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiCalendarSync, HuaweiLink) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
        body(HuaweiCalendarSync(link, Band11.CAPABILITIES, "phone-1"), link)
    }

    private suspend fun HuaweiCalendarSync.sync(link: HuaweiLink, events: List<HuaweiCalendarEvent>) =
        sync({ events }) { file -> HuaweiFileUpload(link).upload(file) }

    @Test
    fun `a band with no list is sent all, then only what changed`() = runTest {
        val app = FakeCalendarApp()
        val band = FakeHuaweiBand().apply { keepCalendar(app) }

        session(band) { calendar, link ->
            assertTrue(calendar.available)
            assertTrue(calendar.sync(link, events))
            val changed = listOf(events[0].copy(title = "Dentist, moved"), events[2], HuaweiCalendarEvent(4, 1_766_300_000_000, 1_766_303_600_000, true, "Holiday"))
            assertTrue(calendar.sync(link, changed))
            assertFalse(calendar.sync(link, changed))
        }

        val (full, entries) = app.files[0]
        assertTrue(full)
        assertEquals(listOf("Dentist", "Call", "Gym"), entries.map { it["title"] })
        assertEquals("phone-1", app.major)
        assertEquals(listOf(3, 1, 2), app.files[1].second.map { (it["operation"] as Number).toInt() })
        assertFalse(app.files[1].first)
        assertEquals(listOf("1_1766000000000", "4_1766300000000", "2_1766100000000"), app.files[1].second.map { it["event_uuid"] })
        assertEquals(4, app.heard.last())
    }

    @Test
    fun `a band that kept a list from before has it cleared, then is sent it whole`() = runTest {
        val app = FakeCalendarApp(major = "phone-1", minor = 5)
        val band = FakeHuaweiBand().apply { keepCalendar(app) }

        session(band) { calendar, link -> assertTrue(calendar.sync(link, events)) }

        assertEquals(listOf(true to 0, true to 3), app.files.map { (full, entries) -> full to entries.size })
    }

    @Test
    fun `text is cut to the band's limit, never inside a character, and a band without the app is sent nothing`() = runTest {
        assertEquals("ab...", HuaweiCalendarSync.cut("abcdefgh", 5))
        assertEquals("a...", HuaweiCalendarSync.cut("a😀bcd", 7))
        assertEquals("short", HuaweiCalendarSync.cut("short", 5))

        val band = FakeHuaweiBand()
        band.withHuaweiLink { link ->
            HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
            assertFalse(HuaweiCalendarSync(link, HuaweiCapabilities.NONE, "phone-1").available)
        }
    }
}
