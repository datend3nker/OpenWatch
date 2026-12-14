package tech.mmarca.openwatch.devices.omron

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.interfaces.ECPublicKey
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import tech.mmarca.openwatch.core.crypto.AesCcm
import tech.mmarca.openwatch.core.crypto.AesCmac

/**
 * A monitor behind the transport, as the protocol's description has it: the monitor's side of
 * the handshake, a memory the session reads and writes, and the faults a test asks for. It is
 * written from the same description as the session, so it holds the session to itself and to
 * the layouts, not to a real monitor: that is the hardware check's part.
 */
public class FakeMonitor(
    private val model: OmronModel = OmronModel.HEM_7188T1,
    public var pairingMode: Boolean = true,
) : OmronTransport {

    public val memory: ByteArray = ByteArray(0x0400)

    /** The key the monitor keeps once a pairing session closed accepted; null before one did. */
    public var keptKey: ByteArray? = null

    /** Every memory command the session sent, opened: its type bytes and address, for a test to read. */
    public val commands: MutableList<ByteArray> = mutableListOf()

    /** How many more data frames go unanswered, as on a link that drops a notification. */
    public var dropAnswers: Int = 0

    /** How many more times the system authentication answers "pending" before "done". */
    public var pendingAuthentications: Int = 0

    /** A read at this address is refused. */
    public var refuseReadAt: Int? = null

    /**
     * How many slots the monitor has written, when its memory is not full: a read that reaches
     * past them is refused, as a real monitor does. Null for a memory that serves every slot.
     */
    public var writtenSlots: Int? = null

    /** A read at this address ends the session instead of being answered. */
    public var endSessionOnReadAt: Int? = null

    /** The close is answered with this code. */
    public var closeCode: Int = 0

    private val entropy = OmronEntropy.System
    private var pendingKey: ByteArray? = null
    private var sessionKey: ByteArray? = null
    private var nonceTail: ByteArray? = null
    private var challenge: ByteArray? = null
    private var proven = false
    private var sent = 0L
    private var registered = false

    override suspend fun control(frame: ByteArray, accept: (ByteArray) -> Boolean): ByteArray {
        val answer = answerControl(frame)
        check(accept(answer)) { "the session did not take the monitor's answer" }
        return answer
    }

    override suspend fun data(frame: ByteArray, accept: (ByteArray) -> Boolean): Boolean {
        val plain = open(frame)
        commands += plain
        if (dropAnswers > 0) {
            dropAnswers--
            return false
        }
        return accept(seal(answerMemory(plain)))
    }

    /** Stores [record] in slot [index]. */
    public fun store(index: Int, record: ByteArray) {
        record.copyInto(memory, model.recordsAddress + index * model.recordSize)
    }

    private fun answerControl(frame: ByteArray): ByteArray = when {
        frame[0] == 0x11.toByte() -> byteArrayOf(0x91.toByte(), 0x00) + frame.copyOfRange(1, 5) + byteArrayOf(0x00)
        frame[0] == OmronSecureSession.HOST && frame[1] == OmronSecureSession.PAIR ->
            if (pairingMode) pairResponse(frame) else REFUSAL
        frame[0] == OmronSecureSession.HOST && frame[1] == OmronSecureSession.START -> startResponse(frame)
        frame[0] == OmronSecureSession.HOST && frame[1] == OmronSecureSession.CHALLENGE -> challengeResponse(frame)
        frame[0] == OmronSecureSession.DATA -> authentication(frame)
        else -> REFUSAL
    }

    private fun pairResponse(frame: ByteArray): ByteArray {
        val hostSalt = frame.copyOfRange(2, 9)
        val hostChallenge = frame.copyOfRange(9, 25)
        val pair: KeyPair = entropy.keyPair()
        val own = pair.public as ECPublicKey
        fun coordinate(from: Int) = BigInteger(1, frame.copyOfRange(from, from + 32).reversedArray())
        val host = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(coordinate(25), coordinate(57)), own.params))
        val secret = KeyAgreement.getInstance("ECDH").apply {
            init(pair.private)
            doPhase(host, true)
        }.generateSecret()
        val salt = entropy.bytes(7)
        val ownChallenge = entropy.bytes(16)
        val label = "btle".toByteArray(Charsets.US_ASCII)
        pendingKey = AesCmac.tag(
            AesCmac.tag(PROTOCOL_SALT, secret),
            byteArrayOf(0x01) + label + hostChallenge + ownChallenge + hostSalt + salt + byteArrayOf(0x01, 0x00),
        )
        fun littleEndian(value: BigInteger): ByteArray {
            val big = value.toByteArray()
            return ByteArray(32) { index -> big.getOrElse(big.size - 1 - index) { 0 } }
        }
        return byteArrayOf(OmronSecureSession.MONITOR, 0x81.toByte()) + salt + ownChallenge +
            littleEndian(own.w.affineX) + littleEndian(own.w.affineY)
    }

    private fun startResponse(frame: ByteArray): ByteArray {
        // A session that did not just pair resumes with the key the monitor kept, if it kept one.
        val key = pendingKey ?: keptKey ?: return REFUSAL
        val hostSalt = frame.copyOfRange(18, 46)
        val salt = entropy.bytes(12) + ByteArray(16)
        val ownChallenge = entropy.bytes(16).also { challenge = it }
        nonceTail = salt.copyOfRange(8, 12) + hostSalt.copyOfRange(8, 12)
        sessionKey = AesCmac.tag(key, salt.copyOfRange(0, 8) + hostSalt.copyOfRange(0, 8))
        hostChallenge = frame.copyOfRange(2, 18)
        sent = 0
        proven = false
        return byteArrayOf(OmronSecureSession.MONITOR, 0x85.toByte()) + ownChallenge + salt
    }

    private var hostChallenge = ByteArray(0)

    private fun challengeResponse(frame: ByteArray): ByteArray {
        val key = sessionKey ?: return REFUSAL
        val tail = nonceTail ?: return REFUSAL
        val proof = AesCcm.decrypt(
            key,
            ByteArray(4) + byteArrayOf(0x80.toByte()) + tail,
            ByteArray(4),
            frame.copyOfRange(2, frame.size - 8),
            frame.copyOfRange(frame.size - 8, frame.size),
        )
        // A host with another key seals a proof this session key does not open. The monitor says nothing: it ends the link.
        if (proof == null || !proof.copyOfRange(0, 16).contentEquals(challenge)) throw FakeLinkEnded()
        proven = true
        val sealed = AesCcm.encrypt(key, ByteArray(5) + tail, ByteArray(4), hostChallenge + ByteArray(16) + entropy.bytes(4), 8)!!
        return byteArrayOf(OmronSecureSession.MONITOR, 0x86.toByte()) + sealed
    }

    private fun authentication(frame: ByteArray): ByteArray {
        val request = open(frame)
        check(request.contentEquals(byteArrayOf(0x20, 0x01, 0x00) + ByteArray(17))) { "not the authentication request" }
        val state = if (pendingAuthentications > 0) 0.also { pendingAuthentications-- } else 1
        return seal(byteArrayOf(0xA0.toByte(), 0x01, 0x00, state.toByte()))
    }

    private fun answerMemory(plain: ByteArray): ByteArray {
        fun u(index: Int) = plain[index].toInt() and 0xFF
        val address = (u(3) shl 8) or u(4)
        return when ((u(1) shl 8) or u(2)) {
            0x0000 -> framed(0x80, 0x00, 0, ByteArray(16) + byteArrayOf(0x00))
            0x0100 -> if (address == endSessionOnReadAt) {
                framedRaw(byteArrayOf(0x08, 0x8F.toByte(), 0x00, 0x00, 0x00, 0x00, 0x03, 0x00))
            } else if (address == refuseReadAt || reachesUnwritten(address, u(5))) {
                framedRaw(byteArrayOf(0x08, 0x81.toByte(), 0x00, plain[3], plain[4], plain[5], 0x04, 0x00))
            } else {
                framed(0x81, 0x00, address, memory.copyOfRange(address, address + u(5)), dataLength = u(5))
            }
            0x01C0 -> {
                plain.copyInto(memory, address, 6, 6 + u(5))
                if (address == model.mirrorAddress + model.clockOffset) {
                    // The monitor takes the mirror's clock record as its own.
                    plain.copyInto(memory, model.settingsAddress + model.clockOffset, 6, 6 + u(5))
                    registered = true
                }
                framed(0x81, 0xC0, address, byteArrayOf(0x00))
            }
            else -> {
                // The close: a pairing session's key is kept only when the session registered and closed clean.
                if (closeCode == 0 && u(2) == 0x00 && registered) pendingKey?.let { keptKey = it }
                pendingKey = null
                framedRaw(byteArrayOf(0x08, 0x8F.toByte(), 0x00, 0x00, 0x00, 0x00, closeCode.toByte(), 0x00))
            }
        }
    }

    private fun reachesUnwritten(address: Int, size: Int): Boolean {
        val written = writtenSlots ?: return false
        val records = model.recordsAddress until model.recordsAddress + model.recordCount * model.recordSize
        return address in records && address + size > model.recordsAddress + written * model.recordSize
    }

    private fun framed(type: Int, subtype: Int, address: Int, payload: ByteArray, dataLength: Int = 0): ByteArray {
        val frame = ByteArray(6 + payload.size + 2)
        frame[1] = type.toByte()
        frame[2] = subtype.toByte()
        frame[3] = (address ushr 8).toByte()
        frame[4] = address.toByte()
        frame[5] = dataLength.toByte()
        payload.copyInto(frame, 6)
        return framedRaw(frame)
    }

    /** [frame] with its length first and, last, the byte that makes its XOR zero. */
    private fun framedRaw(frame: ByteArray): ByteArray {
        frame[0] = frame.size.toByte()
        frame[frame.size - 1] = 0
        frame[frame.size - 1] = frame.fold(0) { xor, byte -> xor xor (byte.toInt() and 0xFF) }.toByte()
        return frame
    }

    private fun open(frame: ByteArray): ByteArray {
        check(proven) { "a data frame before the session was proven" }
        val counter = frame.copyOfRange(1, 5)
        return AesCcm.decrypt(
            sessionKey!!,
            counter + byteArrayOf(0x80.toByte()) + nonceTail!!,
            counter,
            frame.copyOfRange(5, frame.size - 8),
            frame.copyOfRange(frame.size - 8, frame.size),
        ) ?: error("the session's frame does not open")
    }

    public fun seal(plain: ByteArray): ByteArray {
        sent++
        val counter = ByteArray(4) { (sent ushr (8 * it)).toByte() }
        return byteArrayOf(OmronSecureSession.DATA) + counter +
            AesCcm.encrypt(sessionKey!!, counter + byteArrayOf(0x00) + nonceTail!!, counter, plain, 8)!!
    }

    private companion object {
        val REFUSAL = byteArrayOf(0xFF.toByte(), 0x26)
        val PROTOCOL_SALT = "6c888391aaf5a53860370bdb5a6083be".hexToByteArray()
    }
}

/** The simulated monitor ended the link: what a transport raises when the link goes under a session. */
public class FakeLinkEnded : Exception("link dropped")

/** A slot as the monitor stores a reading taken on 2026-12-13 at 21:45:07, unless told otherwise. */
public fun slot(
    systolic: Int = 120,
    diastolic: Int = 80,
    pulse: Int = 60,
    number: Int = 1,
    year: Int = 2026,
    month: Int = 12,
    day: Int = 13,
    hour: Int = 21,
    minute: Int = 45,
    irregular: Boolean = false,
    movement: Boolean = false,
    loose: Boolean = false,
): ByteArray {
    val date = hour or (day shl 5) or (month shl 10) or ((if (irregular) 1 else 0) shl 14) or ((if (movement) 1 else 0) shl 15)
    val clock = 7 or (minute shl 6) or ((if (loose) 1 else 0) shl 12)
    return ByteArray(16).also {
        it[0] = (systolic - 25).toByte()
        it[1] = diastolic.toByte()
        it[2] = pulse.toByte()
        it[3] = (year - 2000).toByte()
        it[4] = date.toByte()
        it[5] = (date ushr 8).toByte()
        it[6] = clock.toByte()
        it[7] = (clock ushr 8).toByte()
        it[10] = number.toByte()
        it[11] = (number ushr 8).toByte()
    }
}
