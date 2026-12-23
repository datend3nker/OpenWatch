package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The primitives, against recorded vectors and the published ones. */
class HuaweiCipherTest {

    private val zeroKey = ByteArray(16)
    private val zeroIv = ByteArray(16)

    @Test
    fun `AES-CBC seals as in the recorded frame and value vectors`() {
        assertEquals(
            "3B89FC79D9055EED5235FE16A08A4D53",
            HuaweiCipher.aesCbcEncrypt(zeroKey, zeroIv, "030405060708".huaweiHexBytes()).huaweiHex(),
        )
        assertEquals(
            "0EA001BB1EDACB098320407D971BF6D0",
            HuaweiCipher.aesCbcEncrypt(zeroKey, zeroIv, "0102CAFE".huaweiHexBytes()).huaweiHex(),
        )
        assertEquals(
            "0102CAFE",
            HuaweiCipher.aesCbcDecrypt(zeroKey, zeroIv, "0EA001BB1EDACB098320407D971BF6D0".huaweiHexBytes()).huaweiHex(),
        )
    }

    @Test
    fun `AES-GCM opens what it sealed, under the same extra data only`() {
        val key = ByteArray(32) { it.toByte() }
        val iv = ByteArray(12) { (it + 1).toByte() }
        val plain = "the result".toByteArray()
        val aad = "hichain_iso_result".toByteArray()

        val sealed = HuaweiCipher.aesGcmEncrypt(key, iv, plain, aad)

        assertEquals(plain.size + 16, sealed.size)
        assertArrayEquals(plain, HuaweiCipher.aesGcmDecrypt(key, iv, sealed, aad))
        assertThrows(HuaweiProtocolException::class.java) { HuaweiCipher.aesGcmDecrypt(key, iv, sealed, "other".toByteArray()) }
        assertThrows(HuaweiProtocolException::class.java) { HuaweiCipher.aesGcmDecrypt(ByteArray(32), iv, sealed, aad) }
    }

    @Test
    fun `AES-GCM takes the 16-byte IV a session's messages carry`() {
        val key = ByteArray(32) { it.toByte() }
        val iv = ByteArray(16) { (0x10 + it).toByte() }

        val sealed = HuaweiCipher.aesGcmEncrypt(key, iv, byteArrayOf(1, 2, 3))

        assertArrayEquals(byteArrayOf(1, 2, 3), HuaweiCipher.aesGcmDecrypt(key, iv, sealed))
    }

    @Test
    fun `HMAC-SHA256 as RFC 4231 has it`() {
        assertEquals(
            "5BDCC146BF60754E6A042426089575C75A003F089D2739839DEC58B964EC3843",
            HuaweiCipher.hmacSha256("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray()).huaweiHex(),
        )
    }

    @Test
    fun `HKDF as RFC 5869 has it`() {
        val derived = HuaweiCipher.hkdfSha256(
            secret = "0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B0B".huaweiHexBytes(),
            salt = "000102030405060708090A0B0C".huaweiHexBytes(),
            info = "F0F1F2F3F4F5F6F7F8F9".huaweiHexBytes(),
            length = 42,
        )

        assertEquals(
            "3CB25F25FAACD57A90434F64D0362F2A2D2D0A90CF1A5A4C5DB02D56ECC4C5BF34007208D5B887185865",
            derived.huaweiHex(),
        )
    }

    @Test
    fun `PBKDF2 with HMAC-SHA256, as its published vector`() {
        assertEquals(
            "C5E478D59288C841AA530DB6845C4C8D962893A001CE4E11A4963873AA98134A",
            HuaweiCipher.pbkdf2Sha256("password", "salt", iterations = 4096, bits = 256).huaweiHex(),
        )
    }

    @Test
    fun `hexadecimal text is written upper-case and read in either case`() {
        assertEquals("00FF1A", byteArrayOf(0, -1, 0x1A).huaweiHex())
        assertArrayEquals(byteArrayOf(0, -1, 0x1A), "00ff1A".huaweiHexBytes())
        assertThrows(HuaweiProtocolException::class.java) { "0g".huaweiHexBytes() }
        assertThrows(HuaweiProtocolException::class.java) { "012".huaweiHexBytes() }
    }
}
