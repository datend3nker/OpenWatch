package tech.mmarca.openwatch.devices.huawei

import java.security.SecureRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The keys and digests of the older handshakes, and the session's seal. */
class HuaweiAuthTest {

    private fun params(authVersion: Int = 1, supportType: Int = 0, authAlgo: Int = 0, encryptMethod: Int = 0) = HuaweiLinkParams(
        protocolVersion = 2,
        sliceSize = 0xF4,
        maxWrite = 20,
        authVersion = authVersion,
        serverNonce = ByteArray(16) { it.toByte() },
        deviceSupportType = supportType,
        authAlgo = authAlgo,
        encryptMethod = encryptMethod,
    )

    private val nonce = ByteArray(32) { (it * 3).toByte() }

    @Test
    fun `a band is first asked for four fields`() {
        assertEquals("0100020003000400", HuaweiLinkParams.request().encode().huaweiHex())
    }

    @Test
    fun `the first answer of a band, as a recorded vector has it`() {
        val frame = "5A001B0001010302001405120001" + "6AA296E37641B10CF8AAF747055D0AA3" + "E89F"

        val read = HuaweiLinkParams.parse(HuaweiFrameReader().feed(frame.huaweiHexBytes()).single().tlv())

        assertEquals(20, read.maxWrite)
        assertEquals(1, read.authVersion)
        assertEquals("6AA296E37641B10CF8AAF747055D0AA3", read.serverNonce.huaweiHex())
        assertEquals(HuaweiFrames.DEFAULT_SLICE_SIZE, read.sliceSize)
        assertEquals(0, read.deviceSupportType)
        assertFalse(read.negotiates)
    }

    @Test
    fun `the answer of a HiChain 3 band names its frames and its handshake`() {
        val read = HuaweiLinkParams.parse(
            huaweiTlv {
                byte(0x01, 2)
                short(0x02, 1022)
                short(0x03, 990)
                short(0x04, 0)
                bytes(0x05, byteArrayOf(0, 1) + ByteArray(16))
                byte(0x07, 4)
                byte(0x09, 0)
            },
        )

        assertEquals(1022, read.sliceSize)
        assertEquals(990, read.maxWrite)
        assertTrue(read.negotiates)
        assertEquals(4, read.authMode)
        assertTrue(read.sealsWithGcm)
        assertTrue(read.randomIv)
    }

    @Test
    fun `the key a plain band's session key travels under, as a recorded bond vector has it`() {
        val auth = HuaweiAuth(params(authVersion = 1), lite = false)

        val wrapped = auth.wrapKey(ByteArray(16), auth.bondKey("FF:FF:FF:FF:FF:CC"), ByteArray(16))

        assertEquals("8845AAB59C8439AED8E971015DC83405C59A6BDB627DC8C3F4CC307421D4450E", wrapped.huaweiHex())
    }

    @Test
    fun `a digest is 64 bytes, and the challenge and the response differ`() {
        for (version in 1..4) {
            val auth = HuaweiAuth(params(authVersion = version), lite = false)

            val challenge = auth.challenge(null, nonce)
            val response = auth.response(null, nonce)

            assertEquals(64, challenge.size)
            assertEquals(64, response.size)
            assertFalse(challenge.contentEquals(response))
            // The second half is the first step, the first half its HMAC under it.
            assertArrayEquals(HuaweiCipher.hmacSha256(challenge.copyOfRange(32, 64), nonce), challenge.copyOf(32))
        }
    }

    @Test
    fun `auth versions 1 and 4 share a secret but not a challenge`() {
        val one = HuaweiAuth(params(authVersion = 1), lite = false)
        val four = HuaweiAuth(params(authVersion = 4), lite = false)

        assertArrayEquals(one.response(null, nonce), four.response(null, nonce))
        assertFalse(one.challenge(null, nonce).contentEquals(four.challenge(null, nonce)))
    }

    @Test
    fun `a HiChain Lite digest depends on the PIN, and on the band's choice of PBKDF2`() {
        val pin = ByteArray(16) { 7 }
        val hmac = HuaweiAuth(params(supportType = 2), lite = true)
        val pbkdf2 = HuaweiAuth(params(supportType = 2, authAlgo = 1), lite = true)

        assertEquals(64, hmac.challenge(pin, nonce).size)
        assertFalse(hmac.challenge(pin, nonce).contentEquals(hmac.challenge(ByteArray(16) { 8 }, nonce)))
        assertFalse(hmac.challenge(pin, nonce).contentEquals(pbkdf2.challenge(pin, nonce)))
    }

    @Test
    fun `with auth version 2 a HiChain Lite digest carries the key itself, padded`() {
        val key = ByteArray(16) { (it + 1).toByte() }
        val auth = HuaweiAuth(params(authVersion = 2, supportType = 2), lite = true)

        val digest = auth.challenge(key, nonce)

        assertEquals(64, digest.size)
        assertArrayEquals(key + byteArrayOf(1, 0), digest.copyOfRange(32, 50))
        assertArrayEquals(ByteArray(14), digest.copyOfRange(50, 64))
    }

    @Test
    fun `the PIN opens with the secret its auth version shares`() {
        val auth = HuaweiAuth(params(authVersion = 1), lite = false)
        val iv = ByteArray(16) { 9 }
        val sealed = HuaweiCipher.aesCbcEncrypt("70FB6C24035FDB552F38898AEEDE3F69".huaweiHexBytes(), iv, byteArrayOf(1, 2, 3))

        assertArrayEquals(byteArrayOf(1, 2, 3), auth.openPin(sealed, iv))
    }

    @Test
    fun `a sealed message is its flag, its IV and its body, and opens to what was sealed`() {
        val cipher = HuaweiSessionCipher(ByteArray(16), gcm = false, randomIv = false, counter = 41, random = SecureRandom())

        val sealed = cipher.seal(byteArrayOf(3, 4, 5, 6, 7, 8))

        assertEquals(listOf(0x7C, 0x7D, 0x7E), sealed.entries.map { it.tag })
        assertEquals(1, sealed.byte(0x7C))
        // The IV's last four bytes count the messages, one on from where the band said.
        assertEquals("0000002A", sealed.bytes(0x7D)!!.copyOfRange(12, 16).huaweiHex())
        assertArrayEquals(byteArrayOf(3, 4, 5, 6, 7, 8), cipher.open(sealed))
    }

    @Test
    fun `the count goes on with each message and starts over at its end`() {
        val cipher = HuaweiSessionCipher(ByteArray(16), gcm = false, randomIv = false, counter = 0xFFFFFFFEL, random = SecureRandom())

        val last = cipher.nextIv().copyOfRange(12, 16).huaweiHex()
        val over = cipher.nextIv().copyOfRange(12, 16).huaweiHex()

        assertEquals("FFFFFFFF", last)
        assertEquals("00000001", over)
    }

    @Test
    fun `a HiChain 3 session's IV is random and its seal is AES-GCM`() {
        val cipher = HuaweiSessionCipher(ByteArray(32) { 1 }, gcm = true, randomIv = true, counter = 0, random = SecureRandom())

        val first = cipher.seal(byteArrayOf(1, 2, 3))
        val second = cipher.seal(byteArrayOf(1, 2, 3))

        assertEquals(16, first.bytes(0x7D)!!.size)
        assertNotEquals(first.bytes(0x7D)!!.huaweiHex(), second.bytes(0x7D)!!.huaweiHex())
        // Three bytes and the 16-byte tag.
        assertEquals(19, first.bytes(0x7E)!!.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), cipher.open(second))
    }

    @Test
    fun `a made-up identity has the shapes the band expects`() {
        val identity = HuaweiIdentity.create(SecureRandom(), "Pixel")

        assertEquals(32, identity.androidId.length)
        assertTrue(identity.androidId.all { it in "0123456789ABCDEF" })
        assertTrue(identity.address.startsWith("FF:FF:FF:"))
        assertEquals(6, identity.serial.size)
        assertEquals(identity.address.replace(":", "").takeLast(6), identity.serial.toString(Charsets.UTF_8))
    }
}
