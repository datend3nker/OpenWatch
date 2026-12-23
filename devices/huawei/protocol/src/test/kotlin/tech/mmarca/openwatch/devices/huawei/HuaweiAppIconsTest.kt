package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** An app's icon for the band, as Huawei Health sent the Band 11 its own and the calendar's on 2026-12-20. */
class HuaweiAppIconsTest {

    private fun ByteArray.words() = ByteBuffer.wrap(this, 8, size - 8).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().let { b -> IntArray(b.remaining()).also(b::get) }

    @Test
    fun `an icon is the size's header, then its pixels, a run of four or more as one`() {
        val red = 0xFFFF0000.toInt()
        val pixels = intArrayOf(0, 0, 0, 0, 0, red, red, 0x7F00FF00)
        val icon = HuaweiAppIcons.encode(4, 2, pixels)
        // The captured 152-pixel icon began 45 23 88 88 98 00 98 00.
        assertEquals("4523888804000200", icon.copyOf(8).joinToString("") { "%02x".format(it) })
        assertEquals(listOf(0x23456789, 0, 5, red, red, 0x7F00FF00), icon.words().toList())
    }

    @Test
    fun `the band's asks are read, and the phone's messages are the capture's`() {
        val ask = HuaweiAppIcons.ask("""{"msgType":6001,"msgBody":{"appPkgName":"com.android.calendar","appInfoHash":"f4757c8e","iconWidth":152,"iconHeight":152,"retCode":10003}}""".toByteArray())!!
        assertTrue(ask.wantsSize)
        assertEquals(152, ask.width)
        assertTrue(HuaweiAppIcons.ask("""{"msgType":6001,"msgBody":{"appPkgName":"com.android.calendar","retCode":10005}}""".toByteArray())!!.done)
        assertTrue(HuaweiAppIcons.ask("""{"msgType":6001,"msgBody":{"appPkgName":"x","appInfoHash":"f4757c8e","iconWidth":0,"iconHeight":0,"retCode":10004}}""".toByteArray())!!.done)
        assertNull(HuaweiAppIcons.ask("""{"msgType":6002,"msgBody":{"retCode":10011}}""".toByteArray()))

        assertEquals(
            """{"msgType":6001,"msgBody":{"appInfoHash":"f4757c8e","appPkgName":"com.android.calendar","appName":"Calendar","retCode":10000}}""",
            HuaweiAppIcons.offer("com.android.calendar", "Calendar", "f4757c8e").toString(Charsets.UTF_8),
        )
        assertEquals(
            """{"msgType":6002,"msgBody":{"appPkgName":"com.android.calendar","retCode":10008,"appInfoHash":"f4757c8e"}}""",
            HuaweiAppIcons.sent("com.android.calendar", "f4757c8e", 10003).toString(Charsets.UTF_8),
        )
        assertEquals("f4757c8e_comandroidcalendar_3.bin", HuaweiAppIcons.file("com.android.calendar", "f4757c8e", 10003, ByteArray(0)).name)
        assertEquals("f4757c8e_comandroidcalendar_1.bin", HuaweiAppIcons.file("com.android.calendar", "f4757c8e", 10001, ByteArray(0)).name)
    }

    @Test
    fun `the hash is eight hex digits of the package and version, and only a band with the ability takes icons`() {
        assertEquals(8, HuaweiAppIcons.hash("com.android.calendar", -1).length)
        assertFalse(HuaweiAppIcons.hash("org.example", 1) == HuaweiAppIcons.hash("org.example", 2))
        assertTrue(HuaweiAppIcons.available(Band11.CAPABILITIES))
        assertFalse(HuaweiAppIcons.available(HuaweiCapabilities(Band11.COMMANDS, ByteArray(0), 0)))
    }
}
