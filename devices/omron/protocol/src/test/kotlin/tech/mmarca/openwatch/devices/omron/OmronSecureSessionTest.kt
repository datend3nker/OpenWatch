package tech.mmarca.openwatch.devices.omron

import java.security.KeyPair
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.crypto.AesCcm
import tech.mmarca.openwatch.core.crypto.AesCmac

/** The session's frames, byte for byte where the layout fixes them, and what it refuses. */
class OmronSecureSessionTest {

    /** Counts up through the bytes it hands out, so a frame's fields can be told apart. */
    private class CountingEntropy : OmronEntropy {
        private var next = 0
        val pairs = mutableListOf<KeyPair>()

        override fun bytes(count: Int): ByteArray = ByteArray(count) { (next++).toByte() }

        override fun keyPair(): KeyPair = OmronEntropy.System.keyPair().also(pairs::add)
    }

    private val key = ByteArray(16) { it.toByte() }

    @Test
    fun `the pairing request is its header, a salt, a challenge and the public key least byte first`() {
        val entropy = CountingEntropy()
        val request = OmronSecureSession(entropy = entropy).pairRequest()

        assertEquals(89, request.size)
        assertEquals("7001", request.copyOfRange(0, 2).toHexString())
        assertArrayEquals(ByteArray(7) { it.toByte() }, request.copyOfRange(2, 9))
        assertArrayEquals(ByteArray(16) { (7 + it).toByte() }, request.copyOfRange(9, 25))
        val public = entropy.pairs.single().public as java.security.interfaces.ECPublicKey
        assertEquals(public.w.affineX, java.math.BigInteger(1, request.copyOfRange(25, 57).reversedArray()))
        assertEquals(public.w.affineY, java.math.BigInteger(1, request.copyOfRange(57, 89).reversedArray()))
    }

    @Test
    fun `the start request is its header, a challenge, and twelve salt bytes before sixteen zeros`() {
        val request = OmronSecureSession(storedKey = key, entropy = CountingEntropy()).startRequest()

        assertEquals(46, request.size)
        assertEquals("7005", request.copyOfRange(0, 2).toHexString())
        assertArrayEquals(ByteArray(16) { it.toByte() }, request.copyOfRange(2, 18))
        assertArrayEquals(ByteArray(12) { (16 + it).toByte() }, request.copyOfRange(18, 30))
        assertArrayEquals(ByteArray(16), request.copyOfRange(30, 46))
    }

    @Test
    fun `the challenge is sealed under a key of both salts, with a nonce that ends in both sides' four bytes`() {
        val session = OmronSecureSession(storedKey = key, entropy = CountingEntropy())
        val hostSalt = session.startRequest().copyOfRange(18, 46)
        val monitorChallenge = ByteArray(16) { (0x40 + it).toByte() }
        val monitorSalt = ByteArray(28) { (0x60 + it).toByte() }

        val request = session.challengeRequest(byteArrayOf(0xF0.toByte(), 0x85.toByte()) + monitorChallenge + monitorSalt)

        val sessionKey = AesCmac.tag(key, monitorSalt.copyOfRange(0, 8) + hostSalt.copyOfRange(0, 8))
        val nonce = ByteArray(4) + byteArrayOf(0x80.toByte()) + monitorSalt.copyOfRange(8, 12) + hostSalt.copyOfRange(8, 12)
        val proof = AesCcm.decrypt(sessionKey, nonce, ByteArray(4), request.copyOfRange(2, 38), request.copyOfRange(38, 46))
        assertEquals("7006", request.copyOfRange(0, 2).toHexString())
        assertArrayEquals(monitorChallenge + ByteArray(16), proof!!.copyOfRange(0, 32))
    }

    @Test
    fun `a data frame is c0, its counter and the sealed bytes, and the counter grows`() = runTest {
        val (session, monitor) = proven()

        val first = session.seal(byteArrayOf(1, 2, 3))
        val second = session.seal(byteArrayOf(1, 2, 3))

        assertEquals("c001000000", first.copyOfRange(0, 5).toHexString())
        assertEquals("c002000000", second.copyOfRange(0, 5).toHexString())
        assertEquals(5 + 3 + 8, first.size)
        assertFalse(first.copyOfRange(5, 16).contentEquals(second.copyOfRange(5, 16)))
        assertArrayEquals(byteArrayOf(9, 8), session.open(monitor.seal(byteArrayOf(9, 8))))
    }

    @Test
    fun `a frame is read once, and one that does not hold does not use its counter up`() = runTest {
        val (session, monitor) = proven()
        val frame = monitor.seal(byteArrayOf(5))
        val altered = frame.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }

        assertThrows(OmronProtocolException::class.java) { session.open(altered) }
        assertArrayEquals(byteArrayOf(5), session.open(frame))
        assertThrows(OmronProtocolException::class.java) { session.open(frame) }
    }

    @Test
    fun `steps out of order, a key of the wrong size and an answer of the wrong shape are refused`() {
        assertThrows(OmronProtocolException::class.java) { OmronSecureSession(storedKey = ByteArray(8)) }
        assertThrows(OmronProtocolException::class.java) { OmronSecureSession(storedKey = key).pairRequest() }
        assertThrows(OmronProtocolException::class.java) { OmronSecureSession().startRequest() }
        assertThrows(OmronProtocolException::class.java) { OmronSecureSession(storedKey = key).seal(byteArrayOf(1)) }
        val pairing = OmronSecureSession().also { it.pairRequest() }
        assertThrows(OmronProtocolException::class.java) { pairing.acceptPairResponse(ByteArray(89)) }
        // The right header, and a public key that is no point of the curve.
        assertThrows(OmronProtocolException::class.java) {
            pairing.acceptPairResponse(byteArrayOf(0xF0.toByte(), 0x81.toByte()) + ByteArray(87) { 1 })
        }
        val resumed = OmronSecureSession(storedKey = key).also { it.startRequest() }
        assertThrows(OmronProtocolException::class.java) { resumed.challengeRequest(ByteArray(46)) }
    }

    @Test
    fun `a proof of another challenge is refused though its tag holds`() {
        val session = OmronSecureSession(storedKey = key, entropy = CountingEntropy())
        val hostSalt = session.startRequest().copyOfRange(18, 46)
        val monitorSalt = ByteArray(28) { (0x60 + it).toByte() }
        session.challengeRequest(byteArrayOf(0xF0.toByte(), 0x85.toByte()) + ByteArray(16) + monitorSalt)
        val sessionKey = AesCmac.tag(key, monitorSalt.copyOfRange(0, 8) + hostSalt.copyOfRange(0, 8))
        val nonce = ByteArray(5) + monitorSalt.copyOfRange(8, 12) + hostSalt.copyOfRange(8, 12)
        val sealed = AesCcm.encrypt(sessionKey, nonce, ByteArray(4), ByteArray(36) { 0x55 }, 8)!!

        assertThrows(OmronProtocolException::class.java) {
            session.acceptChallengeResponse(byteArrayOf(0xF0.toByte(), 0x86.toByte()) + sealed)
        }
        assertThrows(OmronProtocolException::class.java) { session.seal(byteArrayOf(1)) }
    }

    /** A session proven against the simulated monitor, and the monitor, whose `seal` answers it. */
    private suspend fun proven(): Pair<OmronSecureSession, FakeMonitor> {
        val monitor = FakeMonitor()
        val session = OmronSecureSession()
        val take: (ByteArray) -> Boolean = { true }
        session.acceptPairResponse(monitor.control(session.pairRequest(), take))
        val started = monitor.control(session.startRequest(), take)
        session.acceptChallengeResponse(monitor.control(session.challengeRequest(started), take))
        assertTrue(session.key!!.size == 16)
        return session to monitor
    }
}
