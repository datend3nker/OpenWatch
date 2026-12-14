package tech.mmarca.openwatch.devices.omron

import java.time.LocalDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * The link a session talks over, as the protocol needs it: no Bluetooth type in it, so a test
 * stands a monitor up behind it. Before a session starts, whoever opens the link has read the
 * monitor's firmware and software revisions and switched the control, data and notice
 * notifications on, as the vendor's app does; the monitor refuses a handshake that comes
 * without them.
 */
public interface OmronTransport {

    /**
     * Writes [frame] to the control characteristic, with a response, and returns the first
     * notification from it that [accept] takes. Fails when none comes in time.
     */
    public suspend fun control(frame: ByteArray, accept: (ByteArray) -> Boolean): ByteArray

    /**
     * Writes [frame] to the data characteristic, without a response, and waits for a
     * notification on the data channel that [accept] takes. False when none came in time.
     */
    public suspend fun data(frame: ByteArray, accept: (ByteArray) -> Boolean): Boolean
}

/**
 * One session with a monitor, from the token to the close: the handshake over the control
 * channel, then the memory protocol in sealed frames over the data channel.
 *
 * [pair] (the monitor in pairing mode) or [resume] (with the key a pairing left) authenticates.
 * Between [openMemory] and [closeMemory] the memory is read and written. A pairing is only
 * kept by the monitor once [register] has mirrored its settings and set its clock and the
 * close was accepted: until [closeMemory] returns true the key [pair] gave opens nothing later.
 */
public class OmronSession(
    private val transport: OmronTransport,
    private val model: OmronModel,
    private val entropy: OmronEntropy = OmronEntropy.System,
) {
    private var crypto: OmronSecureSession? = null

    /** Pairs: the monitor must be in pairing mode. Returns the key to keep once the session closed accepted. */
    public suspend fun pair(): ByteArray {
        val session = OmronSecureSession(entropy = entropy)
        // Made before the token: the monitor does not wait long between the token and the request.
        val request = session.pairRequest()
        token()
        session.acceptPairResponse(exchange(request, OmronSecureSession.PAIR))
        prove(session)
        return session.key ?: throw OmronProtocolException("the pairing left no key")
    }

    /**
     * Resumes with the [key] a pairing left. A monitor that keeps another refuses
     * ([OmronRefusedException]): it answers the start, which proves nothing, and ends the link
     * on the proof (seen on an X2+ Connect paired with another host since), or leaves it
     * unanswered. Either is taken for the refusal it is; a link lost at that very step by
     * chance reads the same, and the next session puts it right.
     */
    public suspend fun resume(key: ByteArray) {
        val session = OmronSecureSession(storedKey = key, entropy = entropy)
        token()
        prove(session, keyIsOld = true)
    }

    /** The token: four random bytes the monitor echoes, which wakes its control channel. */
    private suspend fun token() {
        val token = entropy.bytes(TOKEN_SIZE)
        transport.control(byteArrayOf(TOKEN) + token + ByteArray(TOKEN_PADDING)) { reply ->
            reply.size >= 2 + TOKEN_SIZE && reply[0] == TOKEN_REPLY && reply[1] == 0.toByte() &&
                reply.copyOfRange(2, 2 + TOKEN_SIZE).contentEquals(token)
        }
    }

    /** The session key agreed and proven both ways, then the monitor's own authentication, asked until it is done. */
    private suspend fun prove(session: OmronSecureSession, keyIsOld: Boolean = false) {
        val started = exchange(session.startRequest(), OmronSecureSession.START)
        val proof = session.challengeRequest(started)
        val proven = try {
            exchange(proof, OmronSecureSession.CHALLENGE)
        } catch (error: CancellationException) {
            throw error
        } catch (error: OmronProtocolException) {
            throw error
        } catch (error: Exception) {
            // The transport's failure: the link gone, or no answer. A key just agreed is not refused that way.
            if (keyIsOld) throw OmronRefusedException(code = null) else throw error
        }
        session.acceptChallengeResponse(proven)
        repeat(AUTH_TRIES) {
            val sealed = transport.control(session.seal(AUTH_REQUEST)) { it.firstOrNull() == OmronSecureSession.DATA || it.isRefusal() }
            if (sealed.isRefusal()) throw OmronRefusedException(sealed[1].toInt() and 0xFF)
            val answer = session.open(sealed)
            if (answer.size != AUTH_REPLY_SIZE || answer[0] != AUTH_REPLY || answer[2] != 0.toByte()) {
                throw OmronProtocolException("the monitor did not authenticate the session")
            }
            when (answer[3].toInt()) {
                AUTH_DONE -> {
                    crypto = session
                    return
                }
                AUTH_DENIED -> throw OmronProtocolException("the monitor denied the session")
                else -> delay(AUTH_RETRY_MILLIS)
            }
        }
        throw OmronProtocolException("the monitor never finished authenticating the session")
    }

    /** One handshake step: [request] out, the monitor's answer to [command] back, or its refusal. */
    private suspend fun exchange(request: ByteArray, command: Byte): ByteArray {
        val expected = (command.toInt() or 0x80).toByte()
        val answer = transport.control(request) { reply ->
            reply.size >= 2 && ((reply[0] == OmronSecureSession.MONITOR && reply[1] == expected) || reply.isRefusal())
        }
        if (answer.isRefusal()) throw OmronRefusedException(answer[1].toInt() and 0xFF)
        return answer
    }

    /** Starts the memory session. */
    public suspend fun openMemory() {
        val reply = command(OmronMemoryPackets.open())
        if (reply !is OmronReply.Control || reply.result != 0) throw OmronProtocolException("the monitor did not open its memory")
    }

    /**
     * Ends the memory session, [failed] telling the monitor it went wrong. True when the
     * monitor accepted the close: only then does it keep what a pairing session wrote.
     */
    public suspend fun closeMemory(failed: Boolean = false): Boolean {
        val reply = command(OmronMemoryPackets.close(failed))
        return reply is OmronReply.Ended && reply.code == 0
    }

    /** [size] bytes from [address], in as many reads as the model's block size asks. */
    public suspend fun read(address: Int, size: Int): ByteArray {
        var data = ByteArray(0)
        while (data.size < size) data += readBlock(address + data.size, minOf(size - data.size, model.blockSize))
        return data
    }

    /** One read of [size] bytes, a block at most. The monitor may refuse it ([OmronReadRefusedException]); the session goes on. */
    private suspend fun readBlock(address: Int, size: Int): ByteArray =
        when (val reply = command(OmronMemoryPackets.read(address, size))) {
            is OmronReply.Block -> reply.data.takeIf { it.size == size } ?: throw OmronProtocolException("a read came back short")
            is OmronReply.ReadRefused -> throw OmronReadRefusedException(reply.code)
            else -> throw OmronProtocolException("the monitor answered a read with something else")
        }

    /** Writes [data] at [address] in one block. */
    public suspend fun write(address: Int, data: ByteArray) {
        if (data.size > model.blockSize) throw OmronProtocolException("a write holds one block at most")
        if (command(OmronMemoryPackets.write(address, data)) !is OmronReply.Control) {
            throw OmronProtocolException("the monitor refused a write")
        }
    }

    /**
     * What makes a pairing stay: the index region mirrored back as it was read, and the clock
     * record set to [now]. In a memory session, before its close.
     */
    public suspend fun register(now: LocalDateTime) {
        val head = read(model.settingsAddress, model.clockOffset)
        // Read as long as the vendor's app reads it; only the record itself is written back.
        val clock = read(model.settingsAddress + model.clockOffset, maxOf(model.clockSize, model.indexSize))
        val stamped = OmronClock.stamped(clock, now) ?: throw OmronProtocolException("the clock record cannot hold this time")
        write(model.mirrorAddress, head.copyOf(model.indexSize))
        write(model.mirrorAddress + model.clockOffset, stamped)
    }

    /**
     * The slots of the monitor's memory, as they are, in the memory's order, up to the first
     * the monitor will not serve. It refuses a read that reaches into a slot it never wrote, so
     * a memory not yet full is read in blocks while it gives them, then a slot at a time to the
     * first refusal: fewer slots than the memory has, none at all from a monitor never used.
     */
    public suspend fun slots(): List<ByteArray> {
        val size = model.recordSize
        val total = model.recordCount * size
        var data = ByteArray(0)
        try {
            while (data.size < total) data += readBlock(model.recordsAddress + data.size, minOf(total - data.size, model.blockSize))
        } catch (_: OmronReadRefusedException) {
            // What the last whole block left of a slot is read again with its slot.
            data = data.copyOf(data.size / size * size)
            while (data.size < total) {
                data += try {
                    readBlock(model.recordsAddress + data.size, size)
                } catch (_: OmronReadRefusedException) {
                    break
                }
            }
        }
        return List(data.size / size) { data.copyOfRange(it * size, (it + 1) * size) }
    }

    /** The clock record as the monitor holds it now ([OmronClock.time] reads it). */
    public suspend fun clock(): ByteArray = read(model.settingsAddress + model.clockOffset, model.clockSize)

    /** Sets the clock to [now], from the [record] just read; the monitor takes a moment to store it. */
    public suspend fun setClock(record: ByteArray, now: LocalDateTime) {
        val stamped = OmronClock.stamped(record, now) ?: throw OmronProtocolException("the clock record cannot hold this time")
        write(model.mirrorAddress + model.clockOffset, stamped)
        delay(CLOCK_SETTLE_MILLIS)
    }

    /**
     * One memory command, sealed, and its answer. An answer of another kind or address is a
     * late one and is passed over; with none in time the command is sealed afresh and sent
     * again. The monitor ending the session instead of answering is its refusal.
     */
    private suspend fun command(plain: ByteArray): OmronReply {
        val session = crypto ?: throw OmronProtocolException("the session is not authenticated")
        val type = OmronMemoryPackets.replyType(plain)
        val address = OmronMemoryPackets.address(plain)
        repeat(COMMAND_TRIES) { attempt ->
            var answer: OmronReply? = null
            transport.data(session.seal(plain)) { frame ->
                val reply = try {
                    OmronMemoryPackets.parse(session.open(frame))
                } catch (_: OmronProtocolException) {
                    null
                }
                val awaited = when (reply) {
                    null -> false
                    is OmronReply.Ended -> true
                    is OmronReply.Control -> reply.type == type && reply.address == address
                    is OmronReply.Block -> type == OmronMemoryPackets.TYPE_BLOCK && reply.address == address
                    is OmronReply.ReadRefused -> type == OmronMemoryPackets.TYPE_BLOCK && reply.address == address
                }
                if (awaited) answer = reply
                awaited
            }
            answer?.let { reply ->
                if (reply is OmronReply.Ended && type != OmronMemoryPackets.TYPE_ENDED) {
                    throw OmronProtocolException("the monitor ended the session instead of answering")
                }
                return reply
            }
            if (attempt < COMMAND_TRIES - 1) delay(COMMAND_RETRY_MILLIS)
        }
        throw OmronProtocolException("the monitor did not answer")
    }

    private fun ByteArray.isRefusal(): Boolean = size >= 2 && this[0] == OmronSecureSession.REFUSAL

    private companion object {
        const val TOKEN: Byte = 0x11
        const val TOKEN_REPLY: Byte = 0x91.toByte()
        const val TOKEN_SIZE = 4
        const val TOKEN_PADDING = 15

        /** "Authenticate the system", sent sealed; the answer is `a0 01 00` and a state. */
        val AUTH_REQUEST = byteArrayOf(0x20, 0x01, 0x00) + ByteArray(17)
        const val AUTH_REPLY: Byte = 0xA0.toByte()
        const val AUTH_REPLY_SIZE = 4
        const val AUTH_DONE = 1
        const val AUTH_DENIED = 2
        const val AUTH_TRIES = 60
        const val AUTH_RETRY_MILLIS = 500L

        const val COMMAND_TRIES = 4
        const val COMMAND_RETRY_MILLIS = 250L
        const val CLOCK_SETTLE_MILLIS = 1_000L
    }
}
