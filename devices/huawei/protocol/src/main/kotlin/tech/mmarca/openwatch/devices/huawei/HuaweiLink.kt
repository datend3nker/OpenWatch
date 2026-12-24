package tech.mmarca.openwatch.devices.huawei

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** The band did not answer in the time a request allows. */
public class HuaweiTimeoutException(message: String) : HuaweiProtocolException(message)

/** The link to the band dropped. */
public class HuaweiLinkLostException(cause: Throwable? = null) : HuaweiProtocolException("the link to the band dropped", cause)

/**
 * The byte pipe to a band, whichever radio carries it: the serial channel of Bluetooth Classic
 * or the band's GATT service. A port, so the protocol is tested without a radio.
 */
public interface HuaweiTransport {

    /**
     * Whether this is Bluetooth Classic. The handshake differs a little by radio: over Classic
     * the band is first asked whether it is free, and the plain handshake ends at the proof.
     */
    public val classic: Boolean

    /** What the band sends, in the pieces the radio delivers. Closed, with its cause, when the link drops. */
    public val incoming: ReceiveChannel<ByteArray>

    /** Sends one frame, cut as the radio needs. */
    public suspend fun write(frame: ByteArray)

    /** Told the most the band takes in one write, once it has said; a radio with a smaller limit keeps its own. */
    public fun limitWrites(bytes: Int) {}
}

/**
 * A link's messages: frames out, frames in, and each answer matched to its request.
 *
 * The band's protocol has no request ids: an answer is known by its service and command alone.
 * So one request waits at a time ([request] takes its turn), and it stops waiting when its time
 * is up: an answer that comes after that is handed on as unasked-for ([unsolicited]) and can be
 * taken for no later request's. What the band sends of its own accord arrives there too, once
 * the session is sealed; before that it is dropped, as nothing a stranger says is acted on.
 *
 * [pump] must run for answers to arrive: [withHuaweiLink] does both.
 */
public class HuaweiLink(
    private val transport: HuaweiTransport,
    /** Each message's direction, command and size; never a value. */
    private val log: (String) -> Unit = {},
) {
    public val classic: Boolean get() = transport.classic

    /** The most one frame holds, which the band says in its first answer. */
    @Volatile
    public var sliceSize: Int = HuaweiFrames.DEFAULT_SLICE_SIZE
        internal set

    @Volatile
    internal var cipher: HuaweiSessionCipher? = null

    /** Whether the handshake is done and messages travel sealed. */
    public val isSealed: Boolean get() = cipher != null

    private val turn = Mutex()
    private val sending = Mutex()

    @Volatile
    private var waiting: Waiter? = null

    @Volatile
    private var lost: Throwable? = null

    private val lostSignal = CompletableDeferred<HuaweiLinkLostException>()

    /**
     * Whether the band has revoked this link's session: it refused a sealed question in plain
     * with [REVOKED]. Within a session the band answers sealed, or in plain with "done" or a
     * code of its own (100003 for one it does not take). Nothing goes through after.
     */
    @Volatile
    public var isRevoked: Boolean = false
        private set

    /** Waits until the link drops, and returns why. */
    public suspend fun awaitLost(): HuaweiLinkLostException = lostSignal.await()

    private val unasked = MutableSharedFlow<HuaweiPacket>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** What the band sends that no request was waiting for. */
    public val unsolicited: SharedFlow<HuaweiPacket> = unasked

    /** Reads the band's messages until the link drops, which it reports by throwing [HuaweiLinkLostException]. */
    public suspend fun pump() {
        val reader = HuaweiFrameReader()
        var cause: Throwable? = null
        try {
            for (bytes in transport.incoming) {
                val packets = try {
                    reader.feed(bytes)
                } catch (malformed: HuaweiProtocolException) {
                    log("in: unreadable frame dropped")
                    continue
                }
                for (packet in packets) route(packet)
            }
        } catch (dropped: kotlinx.coroutines.CancellationException) {
            throw dropped
        } catch (dropped: Exception) {
            cause = dropped
        }
        val gone = HuaweiLinkLostException(cause)
        lost = gone
        waiting?.answer?.completeExceptionally(gone)
        lostSignal.complete(gone)
        throw gone
    }

    private fun route(received: HuaweiPacket) {
        val packet = try {
            opened(received)
        } catch (refused: HuaweiProtocolException) {
            // Its layout, never its bytes: the tags and their sizes.
            val layout = runCatching { received.tlv().entries.joinToString(",") { "%02x:%d".format(it.tag, it.value.size) } }.getOrDefault("unreadable")
            log("in: ${name(received)} (${received.body.size}) does not open [$layout]")
            return
        }
        val waiter = waiting
        if (waiter != null && packet.isOf(waiter.serviceId, waiter.commandId)) {
            waiting = null
            log("in: ${name(packet)} (${packet.body.size})${status(packet)}")
            // A sealed question refused in plain: the session is gone.
            if (isSealed && !isRevoked && packet === received && packet.isStatusOnly && packet.tlv().int(STATUS) == REVOKED) {
                isRevoked = true
                log("session revoked by the band")
            }
            waiter.answer.complete(packet)
            return
        }
        if (!isSealed) {
            log("in: ${name(packet)} (${packet.body.size}) before the session, dropped")
            return
        }
        log("in: ${name(packet)} (${packet.body.size}) unasked${status(packet)}")
        unasked.tryEmit(packet)
    }

    /** The band's status code, where a message carries one: a protocol code, never a value of the wearer's. */
    private fun status(packet: HuaweiPacket): String {
        if (packet.isRaw) return ""
        val code = runCatching { packet.tlv().int(STATUS) }.getOrNull() ?: return ""
        return " code $code"
    }

    /**
     * The bytes of a raw message ([HuaweiPacket.isRaw]) as sent: such a body is sealed as a whole
     * when the band seals it, so it starts with the sealed flag instead of its own layout.
     */
    public fun openRaw(body: ByteArray): ByteArray {
        if (body.size < 3 || body[0] != HuaweiSessionCipher.TAG_SEALED.toByte() || body[1] != 1.toByte() || body[2] != 1.toByte()) {
            return body
        }
        val key = cipher ?: throw HuaweiProtocolException("a sealed message before the session")
        return key.open(HuaweiTlv.parse(body))
    }

    /** [packet] with its body opened, when it came sealed. */
    private fun opened(packet: HuaweiPacket): HuaweiPacket {
        if (packet.isRaw || packet.body.firstOrNull() != HuaweiSessionCipher.TAG_SEALED.toByte()) return packet
        val sealed = packet.tlv()
        if (sealed.byte(HuaweiSessionCipher.TAG_SEALED) != 1) return packet
        val key = cipher ?: throw HuaweiProtocolException("a sealed message before the session")
        return HuaweiPacket(packet.serviceId, packet.commandId, key.open(sealed))
    }

    /**
     * Sends [body] under [serviceId] and [commandId] and returns the band's answer to that
     * command. [sealed] is false only for the handshake's own messages.
     */
    public suspend fun request(
        serviceId: Int,
        commandId: Int,
        body: HuaweiTlv,
        sealed: Boolean = true,
        timeout: Duration = REPLY,
    ): HuaweiPacket = turn.withLock {
        lost?.let { throw HuaweiLinkLostException(it) }
        val waiter = Waiter(serviceId, commandId)
        waiting = waiter
        try {
            write(serviceId, commandId, body, sealed)
            withTimeoutOrNull(timeout) { waiter.answer.await() }
                ?: throw HuaweiTimeoutException("no answer to ${name(serviceId, commandId)}")
        } finally {
            if (waiting === waiter) waiting = null
        }
    }

    /** Sends a message that has no answer, or whose answer the caller takes from [unsolicited]. */
    public suspend fun send(serviceId: Int, commandId: Int, body: HuaweiTlv, sealed: Boolean = true) {
        lost?.let { throw HuaweiLinkLostException(it) }
        write(serviceId, commandId, body, sealed)
    }

    /** Sends [bytes] as they are, sealed as a whole when [sealed]: a piece of a file going to the band. */
    public suspend fun sendRaw(serviceId: Int, commandId: Int, bytes: ByteArray, sealed: Boolean) {
        lost?.let { throw HuaweiLinkLostException(it) }
        val out = if (sealed) {
            (cipher ?: throw HuaweiProtocolException("a sealed message before the session")).seal(bytes).encode()
        } else {
            bytes
        }
        sending.withLock {
            for (frame in HuaweiFrames.encode(serviceId, commandId, out, sliceSize)) transport.write(frame)
        }
    }

    private suspend fun write(serviceId: Int, commandId: Int, body: HuaweiTlv, sealed: Boolean) {
        val plain = body.encode()
        val bytes = if (sealed) {
            (cipher ?: throw HuaweiProtocolException("a sealed message before the session")).seal(plain).encode()
        } else {
            plain
        }
        // One message's frames go out together: another's between them would be read as part of it.
        sending.withLock {
            log("out: ${name(serviceId, commandId)} (${plain.size})")
            for (frame in HuaweiFrames.encode(serviceId, commandId, bytes, sliceSize)) transport.write(frame)
        }
    }

    internal fun limitWrites(bytes: Int) = transport.limitWrites(bytes)

    private class Waiter(val serviceId: Int, val commandId: Int) {
        val answer = CompletableDeferred<HuaweiPacket>()
    }

    public companion object {
        /**
         * The refusal of a revoked session: from then the band refuses every message with this
         * code, in plain, while the link stays up. A Band 11 revokes, about half a minute in, a
         * session set up without its abilities asked first ([HuaweiBandSetup]); its account
         * check ends one the same way at once. Only a new link opens a new session: the band
         * does not answer a second handshake on the same one.
         */
        public const val REVOKED: Int = 100004

        /** How long the band has for an answer, unless the request says otherwise. */
        public val REPLY: Duration = 5.seconds

        /** The tag of a band's status code: 100000 done, others a refusal. */
        private const val STATUS = 0x7F

        private fun name(packet: HuaweiPacket): String = name(packet.serviceId, packet.commandId)

        private fun name(serviceId: Int, commandId: Int): String = "%02x/%02x".format(serviceId, commandId)
    }
}

/**
 * Runs [body] with a [HuaweiLink] over this transport, reading the band's messages meanwhile.
 * A drop of the link fails the request that waits and every one after it.
 */
public suspend fun <T> HuaweiTransport.withHuaweiLink(log: (String) -> Unit = {}, body: suspend (HuaweiLink) -> T): T =
    coroutineScope {
        val link = HuaweiLink(this@withHuaweiLink, log)
        // The reader's end is the link's: what waits on it is failed there, so nothing is thrown here.
        val reader = launch {
            try {
                link.pump()
            } catch (_: HuaweiLinkLostException) {
            }
        }
        try {
            body(link)
        } finally {
            reader.cancel()
        }
    }
