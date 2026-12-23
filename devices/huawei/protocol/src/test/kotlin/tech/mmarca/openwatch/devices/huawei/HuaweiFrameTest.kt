package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The frames, against recorded bytes, and the reader against what a link does to them. */
class HuaweiFrameTest {

    private val four = huaweiTlv {
        int(0x01, 0)
        int(0x02, 0)
        int(0x03, 0)
        int(0x04, 0)
    }.encode()

    @Test
    fun `a short message is one frame with its checksum`() {
        val frames = HuaweiFrames.encode(0x01, 0x02, huaweiTlv { int(0x03, 0x05060708) }.encode())

        assertEquals(listOf("5A0009000102030405060708A4F0"), frames.map { it.huaweiHex() })
    }

    @Test
    fun `the first question a band is asked`() {
        val asked = huaweiTlv {
            empty(0x01)
            empty(0x02)
            empty(0x03)
            empty(0x04)
        }

        val frames = HuaweiFrames.encode(0x01, 0x01, asked.encode())

        assertEquals(listOf("5A000B0001010100020003000400F13B"), frames.map { it.huaweiHex() })
    }

    @Test
    fun `a message too long for the slice size goes in numbered slices, the command in the first`() {
        val frames = HuaweiFrames.encode(0x01, 0x02, four, sliceSize = 0x10)

        assertEquals(
            listOf(
                "5A000B01000102010400000000" + "02" + "CC98",
                "5A000B0201" + "040000000003040000" + "FAD3",
                "5A000A0302" + "0000040400000000" + "37CA",
            ),
            frames.map { it.huaweiHex() },
        )
    }

    @Test
    fun `a message that fits the slice but not with its command is cut as the vendor's app cuts it`() {
        // Nine bytes of room: eight of body and two of command do not fit one frame.
        val body = ByteArray(8) { (it + 1).toByte() }

        val frames = HuaweiFrames.encode(0x01, 0x02, body, sliceSize = 0x10)

        assertEquals(2, frames.size)
        assertEquals("5A000A01000102" + "010203040506", frames[0].huaweiHex().dropLast(4))
        assertEquals("5A00040301" + "0708", frames[1].huaweiHex().dropLast(4))
        assertArrayEquals(body, HuaweiFrameReader().feed(frames[0] + frames[1]).single().body)
    }

    @Test
    fun `the reader gives back each message, sliced or whole`() {
        val reader = HuaweiFrameReader()

        val whole = reader.feed(HuaweiFrames.encode(0x07, 0x0B, four).single()).single()
        val sliced = HuaweiFrames.encode(0x01, 0x02, four, sliceSize = 0x10).flatMap { reader.feed(it) }.single()

        assertTrue(whole.isOf(0x07, 0x0B))
        assertArrayEquals(four, whole.body)
        assertTrue(sliced.isOf(0x01, 0x02))
        assertArrayEquals(four, sliced.body)
        assertEquals(0, whole.tlv().int(0x04))
    }

    @Test
    fun `a frame may arrive in pieces, and several in one read`() {
        val reader = HuaweiFrameReader()
        val first = HuaweiFrames.encode(0x01, 0x08, huaweiTlv { byte(0x01, 80) }.encode()).single()
        val second = HuaweiFrames.encode(0x01, 0x27, huaweiTlv { byte(0x01, 79) }.encode()).single()

        assertTrue(reader.feed(first.copyOf(2)).isEmpty())
        assertTrue(reader.feed(first.copyOfRange(2, 7)).isEmpty())
        val read = reader.feed(first.copyOfRange(7, first.size) + second + second.copyOf(4))
        val last = reader.feed(second.copyOfRange(4, second.size))

        assertEquals(listOf(0x08, 0x27), read.map { it.commandId })
        assertEquals(80, read[0].tlv().byte(0x01))
        assertEquals(0x27, last.single().commandId)
    }

    @Test
    fun `a frame that does not check is refused, and the reader starts clean`() {
        val reader = HuaweiFrameReader()
        val good = HuaweiFrames.encode(0x01, 0x08, huaweiTlv { byte(0x01, 80) }.encode()).single()
        val damaged = good.copyOf().also { it[6] = 0x02 }

        assertThrows(HuaweiProtocolException::class.java) { reader.feed(damaged) }
        assertThrows(HuaweiProtocolException::class.java) { reader.feed(byteArrayOf(0x00, 0x5A)) }

        assertEquals(0x08, reader.feed(good).single().commandId)
    }

    @Test
    fun `a file's data block is not tagged values`() {
        assertTrue(HuaweiPacket(0x2C, 0x05, ByteArray(4)).isRaw)
        assertTrue(HuaweiPacket(0x0A, 0x05, ByteArray(4)).isRaw)
        assertFalse(HuaweiPacket(0x2C, 0x04, ByteArray(4)).isRaw)
    }

    @Test
    fun `the checksum is CRC-16 XMODEM`() {
        assertEquals(0x31C3, HuaweiFrames.crc16("123456789".toByteArray()))
    }
}
