package tech.mmarca.openwatch.devices.huawei

import java.time.DayOfWeek
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A band's alarms, as it lists them and as they are written. */
class HuaweiAlarmsTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    private suspend fun <T> session(band: FakeHuaweiBand, capabilities: HuaweiCapabilities, body: suspend (HuaweiAlarms) -> T): T =
        band.withHuaweiLink { link ->
            HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
            body(HuaweiAlarms(link, capabilities))
        }

    @Test
    fun `an alarm carries its slot, its switch, its time as hour and minute, its days from Monday and its name`() {
        val alarm = HuaweiAlarm(2, enabled = true, hour = 6, minute = 45, days = setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY), name = "Gym")

        val entry = HuaweiAlarms.eventBody(listOf(alarm)).child(0x81)!!.child(0x82)!!

        assertEquals(2, entry.byte(0x03))
        assertEquals(true, entry.bool(0x04))
        assertEquals(0x062D, entry.int(0x05))
        assertEquals(0b1000001, entry.byte(0x06))
        assertEquals("Gym", entry.string(0x07))
        assertEquals(listOf(alarm), HuaweiAlarms.parseList(HuaweiAlarms.eventBody(listOf(alarm))))
    }

    @Test
    fun `no alarms is an empty first slot, and at most the band's slots are sent, five where the model is not known`() {
        val cleared = HuaweiAlarms.eventBody(emptyList()).child(0x81)!!.children(0x82)
        assertEquals(listOf(listOf(0x03)), cleared.map { entry -> entry.entries.map { it.tag } })

        val many = (1..12).map { HuaweiAlarm(it, true, 7, 0) }
        assertEquals(5, HuaweiAlarms.eventBody(many).child(0x81)!!.children(0x82).size)
        assertEquals(10, HuaweiAlarms.eventBody(many, slots = 10).child(0x81)!!.children(0x82).size)

        // Forty for a Band 11, as the Huawei app sent it; ten for a Band 10; five for the rest.
        assertEquals(40, HuaweiAlarms.slotsFor("Candy-B19FB", null))
        assertEquals(10, HuaweiAlarms.slotsFor(null, "HUAWEI Band 10-1A2"))
        assertEquals(5, HuaweiAlarms.slotsFor("Kimi-B19FY", "HUAWEI Band 9-1DC"))
        assertEquals(5, HuaweiAlarms.slotsFor(null, null))
    }

    @Test
    fun `a Band 11 lists its alarms and takes a new list, and has no smart alarm`() = runTest {
        val kept = mutableListOf(HuaweiAlarm(1, true, 7, 30, DayOfWeek.entries.take(5).toSet(), "Alarm"))
        val band = FakeHuaweiBand().apply { keepAlarms(kept) }

        val read = session(band, Band11.CAPABILITIES) { alarms ->
            assertTrue(alarms.canRead && alarms.canWrite)
            assertFalse(alarms.hasSmart)
            val before = alarms.read()
            alarms.write(before + HuaweiAlarm(2, false, 9, 0))
            before to alarms.readSmart()
        }

        assertEquals(7, read.first.single().hour)
        assertNull(read.second)
        assertEquals(listOf(1, 2), kept.map { it.index })
    }

    @Test
    fun `a band with a smart alarm reads and writes it with its window`() = runTest {
        val smart = arrayOf<HuaweiSmartAlarm?>(null)
        val band = FakeHuaweiBand().apply { keepAlarms(mutableListOf(), smart) }
        val withSmart = HuaweiCapabilities(mapOf(0x08 to setOf(0x01, 0x02, 0x03, 0x04)), ByteArray(0), 0)

        val read = session(band, withSmart) { alarms ->
            alarms.writeSmart(HuaweiSmartAlarm(true, 6, 30, setOf(DayOfWeek.MONDAY), windowMinutes = 20))
            alarms.readSmart()
        }

        assertEquals(HuaweiSmartAlarm(true, 6, 30, setOf(DayOfWeek.MONDAY), 20), read)
    }
}
