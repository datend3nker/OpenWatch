package tech.mmarca.openwatch.devices.huawei

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings a band takes from the phone. */
class HuaweiBandSettingsTest {

    @Test
    fun `the wearer's body carries the height, weight, age, birthday, sex and strides`() {
        val info = HuaweiBandSettings.userInfo(HuaweiBody(180, 72.4, LocalDate.of(1990, 5, 17), 36, female = true), Band11.CAPABILITIES)

        assertTrue(info.isOf(0x07, 0x02))
        val body = info.body
        assertEquals(listOf(180, 72, 36), listOf(0x01, 0x02, 0x03).map { body.byte(it) })
        assertEquals((1990 shl 16) or (5 shl 8) or 17, body.int(0x04))
        assertEquals(2, body.byte(0x05))
        assertEquals(listOf(76, 149), listOf(0x06, 0x07).map { body.byte(it) })
    }

    @Test
    fun `an unknown body takes the defaults, and an unknown sex is said only to a band that takes it`() {
        val none = HuaweiBody(null, null, null, null, null)

        val plain = HuaweiBandSettings.userInfo(none, HuaweiCapabilities.NONE).body
        assertEquals(175, plain.byte(0x01))
        assertEquals(65, plain.byte(0x02))
        assertNull(plain.bytes(0x04))
        assertNull(plain.bytes(0x05))
        assertNull(plain.bytes(0x0B))
    }

    @Test
    fun `the goal, the language and units, the date and time formats`() {
        val goal = HuaweiBandSettings.stepGoal(8000).body.child(0x81)!!.child(0x82)!!
        assertEquals(listOf(1, 0), listOf(goal.byte(0x03), goal.byte(0x04)))
        assertEquals(8000, goal.int(0x05))

        val language = HuaweiBandSettings.language("es-ES", imperial = true)
        assertTrue(language.isOf(0x0C, 0x01))
        assertEquals("es-ES", language.body.string(0x01))
        assertEquals(1, language.body.byte(0x02))

        val formats = HuaweiBandSettings.dateFormat(HuaweiDateOrder.DAY_FIRST, hours24 = true).body.child(0x81)!!
        assertEquals(listOf(3, 2), listOf(formats.byte(0x02), formats.byte(0x03)))
    }

    @Test
    fun `an alert carries its threshold only when on, and the sitting reminder its window and days`() {
        val high = HuaweiBandSettings.highHeartRateAlert(120).body
        assertEquals(listOf(1, 120), listOf(high.byte(0x01), high.byte(0x02)))
        val off = HuaweiBandSettings.lowSpo2Alert(null).body
        assertEquals(0, off.byte(0x01))
        assertNull(off.bytes(0x02))

        val reminder = HuaweiBandSettings.activityReminder(
            HuaweiActivityReminder(45, LocalTime.of(9, 0), LocalTime.of(18, 30), setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)),
        ).body.child(0x81)!!
        assertEquals(1, reminder.byte(0x02))
        assertEquals(45, reminder.byte(0x03))
        assertArrayEquals(byteArrayOf(9, 0), reminder.bytes(0x04))
        assertArrayEquals(byteArrayOf(18, 30), reminder.bytes(0x05))
        assertEquals(0b10001, reminder.byte(0x06))
        assertEquals(0, HuaweiBandSettings.activityReminder(null).body.child(0x81)!!.byte(0x02))
    }

    @Test
    fun `a Band 11 takes the health switches, not raise to wake nor the wear side`() {
        val caps = Band11.CAPABILITIES
        assertTrue(HuaweiBandSettings.supported(HuaweiBandSettings.autoHeartRate(true), caps))
        assertTrue(HuaweiBandSettings.supported(HuaweiBandSettings.truSleep(true), caps))
        assertTrue(HuaweiBandSettings.supported(HuaweiBandSettings.autoSpo2(true), caps))
        assertTrue(HuaweiBandSettings.supported(HuaweiBandSettings.disconnectAlert(true), caps))
        assertFalse(HuaweiBandSettings.supported(HuaweiBandSettings.raiseToWake(true), caps))
        assertFalse(HuaweiBandSettings.supported(HuaweiBandSettings.wearSide(true), caps))
    }
}
