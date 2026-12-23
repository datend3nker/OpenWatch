package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The band's quick replies, as Huawei Health sent them to a Band 11 on 2026-12-20. */
class HuaweiQuickRepliesTest {

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test
    fun `the connect and the list are the bytes Huawei Health sends`() {
        assertEquals("010400001b5b", HuaweiQuickReplies.connect().hex())
        // The capture's list began the same way: "OK", then "Yes", each in its own entry.
        assertEquals("010400001b5a820d830404024f4b83050403596573", HuaweiQuickReplies.update(listOf("OK", "Yes")).hex())
    }

    @Test
    fun `a list is read one reply a line, blank lines left out, ten at most, each cut short`() {
        val text = (listOf("  OK ", "", "Yes") + (1..12).map { "Reply $it" } + "x".repeat(80)).joinToString("\n")
        val replies = HuaweiQuickReplies.replies(text)
        assertEquals(HuaweiQuickReplies.MAX, replies.size)
        assertEquals(listOf("OK", "Yes", "Reply 1"), replies.take(3))
        assertEquals(HuaweiQuickReplies.MAX_LENGTH, HuaweiQuickReplies.replies("x".repeat(80)).single().length)
    }

    @Test
    fun `only a band with the newer ability takes a list`() {
        assertTrue(HuaweiQuickReplies.available(Band11.CAPABILITIES))
        assertFalse(HuaweiQuickReplies.available(HuaweiCapabilities(Band11.COMMANDS, ByteArray(0), 0)))
    }
}
