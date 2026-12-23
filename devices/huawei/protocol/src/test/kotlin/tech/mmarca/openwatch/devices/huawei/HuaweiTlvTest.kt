package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The tagged values, byte for byte, with the lengths recorded vectors fix. */
class HuaweiTlvTest {

    @Test
    fun `a length is seven bits a byte with the highest first`() {
        assertEquals("00", HuaweiTlv.encodeLength(0).huaweiHex())
        assertEquals("11", HuaweiTlv.encodeLength(17).huaweiHex())
        assertEquals("7F", HuaweiTlv.encodeLength(127).huaweiHex())
        assertEquals("8100", HuaweiTlv.encodeLength(0x80).huaweiHex())
        assertEquals("834C", HuaweiTlv.encodeLength(460).huaweiHex())
        assertEquals("818000", HuaweiTlv.encodeLength(16384).huaweiHex())
    }

    @Test
    fun `values are written big-endian in the order given`() {
        val tlv = huaweiTlv {
            empty(0x01)
            byte(0x02, 0xFE)
            bool(0x03, true)
            short(0x04, 0xCAFE)
            int(0x05, 0x05060708)
            long(0x06, 0x0102030405060708)
            string(0x07, "né")
            bytes(0x7F, byteArrayOf(0x00, 0x01, 0x86.toByte(), 0xA0.toByte()))
        }

        assertEquals(
            "0100" + "0201FE" + "030101" + "0402CAFE" + "050405060708" + "06080102030405060708" + "07036EC3A9" + "7F04000186A0",
            tlv.encode().huaweiHex(),
        )
    }

    @Test
    fun `what was written reads back, a long value under a two-byte length`() {
        val long = ByteArray(460) { it.toByte() }
        val read = HuaweiTlv.parse(
            huaweiTlv {
                bytes(0x01, long)
                short(0x02, 1022)
                int(0x03, -1)
                byte(0x04, 0x90)
                string(0x05, "Candy")
            }.encode(),
        )

        assertArrayEquals(long, read.bytes(0x01))
        assertEquals(1022, read.int(0x02))
        assertEquals(-1, read.int(0x03))
        assertEquals(0xFFFFFFFFL, read.long(0x03))
        assertEquals(0x90, read.byte(0x04))
        assertEquals("Candy", read.string(0x05))
        assertTrue(0x05 in read)
        assertFalse(0x06 in read)
        assertNull(read.bytes(0x06))
        assertNull(read.int(0x06))
    }

    @Test
    fun `a value read as a body gives its own values, and a tag may come more than once`() {
        val tlv = HuaweiTlv.parse(
            huaweiTlv {
                child(0x81) {
                    child(0x82) { byte(0x03, 1) }
                    child(0x82) { byte(0x03, 2) }
                }
            }.encode(),
        )

        val entries = tlv.child(0x81)!!.children(0x82)

        assertEquals(listOf(1, 2), entries.map { it.byte(0x03) })
        assertEquals(1, tlv.child(0x81)!!.child(0x82)!!.byte(0x03))
    }

    @Test
    fun `a lone zero byte at the end is not a value`() {
        val tlv = HuaweiTlv.parse("0102030400".huaweiHexBytes())

        assertEquals(1, tlv.entries.size)
        assertEquals("0304", tlv.bytes(0x01)!!.huaweiHex())
    }

    @Test
    fun `a body's layout names its tags and sizes, inside a body too, never a value`() {
        val tlv = huaweiTlv { child(0x81) { byte(0x02, 1); int(0x03, 1_766_400) }; int(0x7F, 100_000); bytes(0x90, byteArrayOf(1)) }

        assertEquals("81{02:1,03:4},7f:4,90:1", tlv.layout())
    }

    @Test
    fun `a value that runs past its body is refused`() {
        assertThrows(HuaweiProtocolException::class.java) { HuaweiTlv.parse("010503".huaweiHexBytes()) }
        assertThrows(HuaweiProtocolException::class.java) { HuaweiTlv.parse("0181".huaweiHexBytes()) }
        assertThrows(HuaweiProtocolException::class.java) { HuaweiTlv.parse(ByteArray(2), offset = 1, length = 4) }
    }
}
