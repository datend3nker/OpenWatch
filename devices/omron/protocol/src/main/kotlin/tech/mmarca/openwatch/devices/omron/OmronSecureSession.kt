package tech.mmarca.openwatch.devices.omron

import java.math.BigInteger
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import tech.mmarca.openwatch.core.crypto.AesCcm
import tech.mmarca.openwatch.core.crypto.AesCmac

/** The session's protocol went wrong: an answer of the wrong shape, a tag that does not hold, a step out of order. */
public open class OmronProtocolException(message: String) : Exception(message)

/**
 * The monitor refused a step of the handshake: it is not in pairing mode, or the key is not the
 * one it keeps (another host paired with it since). With its error frame (`ff` and a [code]),
 * or with no word at all ([code] null): an X2+ Connect given a proof sealed by a key it no
 * longer keeps ends the link.
 */
public class OmronRefusedException(public val code: Int?) : OmronProtocolException("the monitor refused the session")

/** The monitor would not serve a read, and said why with a [code]: the address holds nothing yet. The session goes on. */
public class OmronReadRefusedException(public val code: Int) : OmronProtocolException("the monitor refused a read")

/** Where the session's random bytes and its key pair come from: the system's, or a test's. */
public interface OmronEntropy {
    public fun bytes(count: Int): ByteArray

    /** A fresh P-256 key pair. */
    public fun keyPair(): KeyPair

    public object System : OmronEntropy {
        private val random = SecureRandom()

        override fun bytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

        override fun keyPair(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }.generateKeyPair()
    }
}

/**
 * The secure session's cryptography, without its transport: the frames a host sends and what
 * it makes of the monitor's answers.
 *
 * Pairing (the monitor in pairing mode) exchanges P-256 public keys, a salt and a challenge
 * each ([pairRequest], [acceptPairResponse]); the shared secret, through AES-CMAC under the
 * protocol's salt, gives the 16-byte [key] the monitor and the host keep. Every session, the
 * first and each later one that resumes with the stored key, then agrees a session key from
 * fresh salts ([startRequest]), proves it both ways ([challengeRequest],
 * [acceptChallengeResponse]) and carries its frames under AES-CCM with an 8-byte tag and a
 * counter that only grows ([seal], [open]).
 *
 * A host's frames start `70` and a command (`01` pair, `05` start, `06` challenge); the
 * monitor's start `f0` and the command with its top bit set. A data frame is `c0`, the
 * counter (4 bytes, little-endian), the ciphertext and its tag.
 */
public class OmronSecureSession(
    storedKey: ByteArray? = null,
    private val entropy: OmronEntropy = OmronEntropy.System,
) {
    init {
        if (storedKey != null && storedKey.size != KEY_SIZE) throw OmronProtocolException("a stored key is 16 bytes")
    }

    /** Whether this session pairs, rather than resumes with a stored key. */
    public val isPairing: Boolean = storedKey == null

    /** The key both sides keep: the stored one, or the one a pairing derived once its answer came. */
    public var key: ByteArray? = storedKey?.copyOf()
        private set

    private var keyPair: KeyPair? = null
    private var ownSalt: ByteArray? = null
    private var ownChallenge: ByteArray? = null
    private var startChallenge: ByteArray? = null
    private var startSalt: ByteArray? = null
    private var sessionKey: ByteArray? = null
    private var nonceTail: ByteArray? = null
    private var proven = false
    private var sent = 0L
    private var received = 0L

    /** The pairing request: `70 01`, a 7-byte salt, a 16-byte challenge and the public key (x then y, each little-endian). */
    public fun pairRequest(): ByteArray {
        if (!isPairing) throw OmronProtocolException("a resumed session does not pair")
        val pair = entropy.keyPair().also { keyPair = it }
        val salt = entropy.bytes(SALT_SIZE).also { ownSalt = it }
        val challenge = entropy.bytes(CHALLENGE_SIZE).also { ownChallenge = it }
        return byteArrayOf(HOST, PAIR) + salt + challenge + encoded(pair.public as ECPublicKey)
    }

    /** Takes the monitor's `f0 81` answer and derives [key] from the shared secret. */
    public fun acceptPairResponse(response: ByteArray) {
        val pair = keyPair ?: throw OmronProtocolException("no pairing request was made")
        val salt = ownSalt ?: throw OmronProtocolException("no pairing request was made")
        val challenge = ownChallenge ?: throw OmronProtocolException("no pairing request was made")
        expect(response, PAIR, PAIR_FRAME_SIZE)
        val peerSalt = response.copyOfRange(2, 2 + SALT_SIZE)
        val peerChallenge = response.copyOfRange(2 + SALT_SIZE, 2 + SALT_SIZE + CHALLENGE_SIZE)
        val secret = try {
            val peer = decoded(response.copyOfRange(PAIR_FRAME_SIZE - 2 * COORDINATE, PAIR_FRAME_SIZE), pair.public as ECPublicKey)
            KeyAgreement.getInstance("ECDH").apply {
                init(pair.private)
                doPhase(peer, true)
            }.generateSecret()
        } catch (_: GeneralSecurityException) {
            throw OmronProtocolException("the monitor's public key is not a point of the curve")
        }
        val macKey = AesCmac.tag(PROTOCOL_SALT, secret)
        key = AesCmac.tag(macKey, byteArrayOf(0x01) + LABEL + challenge + peerChallenge + salt + peerSalt + byteArrayOf(0x01, 0x00))
    }

    /** The start of the encrypted part: `70 05`, a 16-byte challenge and a 28-byte salt (12 random bytes, then zeros). */
    public fun startRequest(): ByteArray {
        if (key == null) throw OmronProtocolException("there is no key yet")
        val challenge = entropy.bytes(CHALLENGE_SIZE).also { startChallenge = it }
        val salt = (entropy.bytes(8) + entropy.bytes(4) + ByteArray(16)).also { startSalt = it }
        return byteArrayOf(HOST, START) + challenge + salt
    }

    /**
     * Takes the monitor's `f0 85` answer, derives the session key from both salts, and returns
     * the proof of it: `70 06` and the monitor's challenge, sealed.
     */
    public fun challengeRequest(startResponse: ByteArray): ByteArray {
        val longTerm = key ?: throw OmronProtocolException("there is no key yet")
        val salt = startSalt ?: throw OmronProtocolException("no start request was made")
        expect(startResponse, START, START_FRAME_SIZE)
        val peerChallenge = startResponse.copyOfRange(2, 2 + CHALLENGE_SIZE)
        val peerSalt = startResponse.copyOfRange(2 + CHALLENGE_SIZE, START_FRAME_SIZE)
        // The monitor's four bytes, then the host's: what every frame's nonce ends with.
        val tail = (peerSalt.copyOfRange(8, 12) + salt.copyOfRange(8, 12)).also { nonceTail = it }
        val session = AesCmac.tag(longTerm, peerSalt.copyOfRange(0, 8) + salt.copyOfRange(0, 8)).also { sessionKey = it }
        sent = 0
        received = 0
        proven = false
        val proof = peerChallenge + ByteArray(16) + entropy.bytes(4)
        val sealed = AesCcm.encrypt(session, ByteArray(4) + FROM_HOST + tail, ByteArray(4), proof, TAG_SIZE)
            ?: throw OmronProtocolException("the challenge could not be sealed")
        return byteArrayOf(HOST, CHALLENGE) + sealed
    }

    /** Takes the monitor's `f0 86` answer: its proof, which must hold this session's own challenge. */
    public fun acceptChallengeResponse(response: ByteArray) {
        val session = sessionKey ?: throw OmronProtocolException("no challenge was made")
        val tail = nonceTail ?: throw OmronProtocolException("no challenge was made")
        val challenge = startChallenge ?: throw OmronProtocolException("no challenge was made")
        expect(response, CHALLENGE, START_FRAME_SIZE)
        val proof = AesCcm.decrypt(
            session,
            ByteArray(4) + FROM_MONITOR + tail,
            ByteArray(4),
            response.copyOfRange(2, response.size - TAG_SIZE),
            response.copyOfRange(response.size - TAG_SIZE, response.size),
        ) ?: throw OmronProtocolException("the monitor's proof does not hold")
        if (!proof.copyOfRange(0, CHALLENGE_SIZE).contentEquals(challenge)) {
            throw OmronProtocolException("the monitor's proof is of another challenge")
        }
        proven = true
    }

    /** [plaintext] as a data frame, under the next counter. */
    public fun seal(plaintext: ByteArray): ByteArray {
        val (session, tail) = proved()
        if (plaintext.size > MAX_PLAINTEXT) throw OmronProtocolException("a frame holds 231 bytes at most")
        val counter = counterBytes(++sent)
        val sealed = AesCcm.encrypt(session, counter + FROM_HOST + tail, counter, plaintext, TAG_SIZE)
            ?: throw OmronProtocolException("the frame could not be sealed")
        return byteArrayOf(DATA) + counter + sealed
    }

    /**
     * What the monitor's data [frame] holds. Its counter must be past the last one taken, so a
     * frame is read once; one that does not hold leaves the counter where it was.
     */
    public fun open(frame: ByteArray): ByteArray {
        val (session, tail) = proved()
        if (frame.size < DATA_HEADER + TAG_SIZE || frame[0] != DATA) throw OmronProtocolException("not a data frame")
        val counter = frame.copyOfRange(1, DATA_HEADER)
        val count = counter.foldIndexed(0L) { index, sum, byte -> sum or ((byte.toLong() and 0xFF) shl (8 * index)) }
        if (count <= received) throw OmronProtocolException("a frame's counter went back")
        val plaintext = AesCcm.decrypt(
            session,
            counter + FROM_MONITOR + tail,
            counter,
            frame.copyOfRange(DATA_HEADER, frame.size - TAG_SIZE),
            frame.copyOfRange(frame.size - TAG_SIZE, frame.size),
        ) ?: throw OmronProtocolException("a frame's tag does not hold")
        received = count
        return plaintext
    }

    private fun proved(): Pair<ByteArray, ByteArray> {
        val session = sessionKey
        val tail = nonceTail
        if (!proven || session == null || tail == null) throw OmronProtocolException("the session is not proven yet")
        return session to tail
    }

    private fun expect(response: ByteArray, command: Byte, size: Int) {
        if (response.size != size || response[0] != MONITOR || response[1] != (command.toInt() or 0x80).toByte()) {
            throw OmronProtocolException("the answer is not the one this step waits for")
        }
    }

    private fun counterBytes(count: Long) = ByteArray(4) { (count ushr (8 * it)).toByte() }

    private fun encoded(key: ECPublicKey): ByteArray = littleEndian(key.w.affineX) + littleEndian(key.w.affineY)

    /** A coordinate as 32 bytes, least significant first. */
    private fun littleEndian(value: BigInteger): ByteArray {
        val big = value.toByteArray()
        return ByteArray(COORDINATE) { index -> big.getOrElse(big.size - 1 - index) { 0 } }
    }

    private fun decoded(bytes: ByteArray, own: ECPublicKey): java.security.PublicKey {
        fun coordinate(from: Int) = BigInteger(1, bytes.copyOfRange(from, from + COORDINATE).reversedArray())
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(coordinate(0), coordinate(COORDINATE)), own.params))
    }

    public companion object {
        public const val KEY_SIZE: Int = 16

        /** The first byte of a host's handshake frame, of the monitor's, and of a data frame from either. */
        public const val HOST: Byte = 0x70
        public const val MONITOR: Byte = 0xF0.toByte()
        public const val DATA: Byte = 0xC0.toByte()

        /** The first byte of the monitor's refusal; its code follows. */
        public const val REFUSAL: Byte = 0xFF.toByte()

        public const val PAIR: Byte = 0x01
        public const val START: Byte = 0x05
        public const val CHALLENGE: Byte = 0x06

        private const val SALT_SIZE = 7
        private const val CHALLENGE_SIZE = 16
        private const val COORDINATE = 32
        private const val PAIR_FRAME_SIZE = 2 + SALT_SIZE + CHALLENGE_SIZE + 2 * COORDINATE
        private const val START_FRAME_SIZE = 46
        private const val TAG_SIZE = 8
        private const val DATA_HEADER = 5
        private const val MAX_PLAINTEXT = 231
        private val FROM_HOST = byteArrayOf(0x80.toByte())
        private val FROM_MONITOR = byteArrayOf(0x00)
        private val LABEL = "btle".toByteArray(Charsets.US_ASCII)

        /** The key the shared secret is hashed under: the protocol's, the same for every monitor. */
        private val PROTOCOL_SALT = byteArrayOf(
            0x6c, 0x88.toByte(), 0x83.toByte(), 0x91.toByte(), 0xaa.toByte(), 0xf5.toByte(), 0xa5.toByte(), 0x38,
            0x60, 0x37, 0x0b, 0xdb.toByte(), 0x5a, 0x60, 0x83.toByte(), 0xbe.toByte(),
        )
    }
}
