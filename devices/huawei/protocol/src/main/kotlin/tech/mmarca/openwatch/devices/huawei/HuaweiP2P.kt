package tech.mmarca.openwatch.devices.huawei

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One message between a phone module and an app on the band (service 0x34). */
public class HuaweiP2PMessage(
    /** 1 a ping, 2 data, 3 an acknowledgement. */
    public val command: Int,
    public val sequence: Int,
    public val source: String,
    public val destination: String,
    public val data: ByteArray?,
    public val code: Int?,
)

/**
 * The band's channel between the phone and the apps on it, by package name: a ping, which the
 * app answers with a code when it listens; data, which the other side acknowledges with a code;
 * the acknowledgement itself. Each message carries a sequence number, which an acknowledgement
 * repeats. Every message is sent unawaited on the link, and what comes back arrives unasked.
 */
public class HuaweiP2P(private val link: HuaweiLink) {
    private var sequence = 1

    @Synchronized
    private fun nextSequence(): Int {
        sequence = (sequence + 1) % (Short.MAX_VALUE - 1)
        return sequence
    }

    /** Pings the app [destination] on the band; its acknowledgement's code, or null when it is silent. */
    public suspend fun ping(destination: String, timeout: Duration = WAIT): Int? = exchange(timeout) { incoming ->
        val number = nextSequence()
        send(PING, number, PING_SOURCE, destination, null, null, null, null)
        incoming.firstOrNullWithin(timeout) { it.command == ACK && it.sequence == number }?.code
    }

    /**
     * Sends [data] from the phone module [module] to the app [destination] and returns the data
     * the app sends back, acknowledging it; null when no answer comes in [timeout].
     */
    public suspend fun request(
        module: String,
        destination: String,
        localFingerprint: String,
        destinationFingerprint: String,
        data: ByteArray,
        timeout: Duration = WAIT,
    ): ByteArray? = exchange(timeout) { incoming ->
        send(DATA, nextSequence(), module, destination, localFingerprint, destinationFingerprint, data, null)
        val answer = incoming.firstOrNullWithin(timeout) { it.command == DATA && it.source == destination } ?: return@exchange null
        acknowledge(answer, ACCEPTED)
        answer.data
    }

    /**
     * Runs [during] while listening to the app [source], and returns the first data it sends from
     * then until [timeout] after [during] ends, acknowledged; null when none comes. For an app that
     * answers a file sent to it over P2P.
     */
    public suspend fun dataAround(source: String, timeout: Duration = WAIT, during: suspend () -> Unit): ByteArray? = exchange(timeout) { incoming ->
        during()
        val answer = incoming.firstOrNullWithin(timeout) { it.command == DATA && it.source == source } ?: return@exchange null
        acknowledge(answer, ACCEPTED)
        answer.data
    }

    /** Sends [data] from the phone module [module] to the app [destination], waiting for nothing back. */
    public suspend fun send(module: String, destination: String, localFingerprint: String, destinationFingerprint: String, data: ByteArray) {
        send(DATA, nextSequence(), module, destination, localFingerprint, destinationFingerprint, data, null)
    }

    /** Acknowledges [message] with [code], from where it was sent to back to where it came from. */
    public suspend fun acknowledge(message: HuaweiP2PMessage, code: Int) {
        send(ACK, message.sequence, message.destination, message.source, null, null, null, code)
    }

    private suspend fun <T> exchange(timeout: Duration, body: suspend (Channel<HuaweiP2PMessage>) -> T): T = coroutineScope {
        val incoming = Channel<HuaweiP2PMessage>(Channel.UNLIMITED)
        // Listening before the message goes, so its answer is not missed.
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.filter { it.isOf(SERVICE, COMMAND) }.collect { packet -> parse(packet.tlv())?.let { incoming.send(it) } }
        }
        // A link that drops ends the wait at once, with the drop as its failure: no answer will come.
        val lost = launch(start = CoroutineStart.UNDISPATCHED) { throw link.awaitLost() }
        try {
            body(incoming)
        } finally {
            listening.cancel()
            lost.cancel()
        }
    }

    private suspend fun Channel<HuaweiP2PMessage>.firstOrNullWithin(timeout: Duration, accept: (HuaweiP2PMessage) -> Boolean): HuaweiP2PMessage? =
        withTimeoutOrNull(timeout) {
            var found: HuaweiP2PMessage? = null
            while (found == null) {
                val message = receive()
                if (accept(message)) found = message
            }
            found
        }

    private suspend fun send(
        command: Int,
        number: Int,
        source: String,
        destination: String,
        localFingerprint: String?,
        destinationFingerprint: String?,
        data: ByteArray?,
        code: Int?,
    ) {
        link.send(
            SERVICE,
            COMMAND,
            huaweiTlv {
                byte(0x01, command)
                short(0x02, number)
                string(0x03, source)
                string(0x04, destination)
                if (command == DATA) {
                    string(0x05, localFingerprint.orEmpty())
                    string(0x06, destinationFingerprint.orEmpty())
                }
                if (data != null && data.isNotEmpty()) bytes(0x07, data)
                if (command == ACK) int(0x08, code ?: ACCEPTED)
            },
        )
    }

    public companion object {
        public const val SERVICE: Int = 0x34
        public const val COMMAND: Int = 0x01
        public const val PING: Int = 1
        public const val DATA: Int = 2
        public const val ACK: Int = 3

        /** What a ping is sent from: the vendor's app. */
        public const val PING_SOURCE: String = "com.huawei.health"

        /** The code that says a message was taken. */
        public const val ACCEPTED: Int = 0xCF

        /** The code an app answers a ping with when it listens. */
        public const val LISTENING: Int = 0xCA

        private val WAIT: Duration = 5.seconds

        /** A message's fields; null for one that does not read. */
        public fun parse(body: HuaweiTlv): HuaweiP2PMessage? = HuaweiP2PMessage(
            command = body.byte(0x01) ?: return null,
            sequence = body.int(0x02) ?: return null,
            source = body.string(0x03) ?: return null,
            destination = body.string(0x04) ?: return null,
            data = body.bytes(0x07),
            code = body.int(0x08),
        )
    }
}
