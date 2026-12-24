package tech.mmarca.openwatch.devices.huawei

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The band's older file service (service 0x0A), on bands from before the newer one
 * ([HuaweiFileDownload]), as a MagicWatch 2 keeps its routes there: the band names the files of
 * a workout's route when asked by the workout's number ([routeFileNames]), says the transfer's
 * terms and each file's size, and sends each block it is asked for (by name, offset and size)
 * as numbered pieces of its own accord, counted from zero in each block.
 * Checked against a simulated band only.
 */
public class HuaweiOlderFileDownload(private val link: HuaweiLink) {

    /** The names of the route files the band kept for its workout [workoutNumber]; none where it kept none. */
    public suspend fun routeFileNames(workoutNumber: Int): List<String> {
        val answer = link.request(
            SERVICE,
            INIT,
            huaweiTlv {
                byte(0x02, ROUTE)
                child(0x86) {
                    byte(0x07, 1)
                    child(0x88) { short(0x09, workoutNumber) }
                }
            },
        ).tlv()
        val names = answer.string(0x01) ?: answer.child(0x8B)?.child(0x8C)?.string(0x0D) ?: return emptyList()
        return names.split(';').map(String::trim).filter(String::isNotEmpty)
    }

    /** The route file [name], or an empty array where the band has none. */
    public suspend fun download(name: String): ByteArray {
        val terms = link.request(SERVICE, PARAMETERS, huaweiTlv { byte(0x06, ROUTE); byte(0x07, ROUTE_TERMS) }).tlv()
        val maxBlock = terms.int(0x04)?.takeIf { it > 0 } ?: throw HuaweiProtocolException("a transfer without its block size")
        val wait = maxOf((terms.int(0x05) ?: 0).seconds, MIN_WAIT)
        val size = link.request(SERVICE, INFO, huaweiTlv { string(0x01, name) }).tlv().int(0x02)?.takeIf { it > 0 } ?: return ByteArray(0)
        if (size > MAX_FILE) throw HuaweiProtocolException("a file larger than any a band holds")
        val file = receive(name, size, maxBlock, wait)
        link.send(SERVICE, COMPLETE, huaweiTlv { bool(0x06, true) })
        return file
    }

    private suspend fun receive(name: String, size: Int, maxBlock: Int, wait: Duration): ByteArray = coroutineScope {
        val pieces = Channel<HuaweiPacket>(Channel.UNLIMITED)
        // Listening before the first request, so no piece is missed.
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.filter { it.isOf(SERVICE, DATA) }.collect { pieces.send(it) }
        }
        try {
            val file = ByteArray(size)
            var have = 0
            while (have < size) {
                val blockStart = have
                val blockSize = minOf(size - have, maxBlock)
                val asked = link.request(SERVICE, BLOCK, huaweiTlv {
                    string(0x01, name)
                    int(0x02, blockStart)
                    int(0x03, blockSize)
                }).tlv()
                asked.int(STATUS)?.takeIf { it != OK }?.let { throw HuaweiRefusedException(it) }
                var expected = 0
                while (have < blockStart + blockSize) {
                    val piece = withTimeoutOrNull(wait) { pieces.receive() } ?: throw HuaweiTimeoutException("the band stopped sending its file")
                    val data = link.openRaw(piece.body)
                    if (data.isEmpty()) throw HuaweiProtocolException("a file piece without its number")
                    if ((data[0].toInt() and 0xFF) != expected) throw HuaweiProtocolException("a file piece out of order")
                    expected++
                    val take = minOf(data.size - 1, size - have)
                    data.copyInto(file, have, 1, 1 + take)
                    have += take
                }
            }
            file
        } finally {
            listening.cancel()
        }
    }

    public companion object {
        public const val SERVICE: Int = 0x0A
        internal const val INIT = 0x01
        internal const val PARAMETERS = 0x02
        internal const val INFO = 0x03
        internal const val BLOCK = 0x04
        internal const val DATA = 0x05
        internal const val COMPLETE = 0x06

        /** Whether the band keeps its routes on this service: one whose routes are not on the newer one. */
        public fun keepsRoutes(capabilities: HuaweiCapabilities): Boolean =
            !capabilities.routesOnFileService && capabilities.supports(SERVICE, INIT) && capabilities.supports(SERVICE, BLOCK)

        /** A route's files, in the service's own numbering of kinds. */
        private const val ROUTE = 0x02

        /** What goes with a route's terms; not known. */
        private const val ROUTE_TERMS = 0x03
        private const val STATUS = 0x7F
        private const val OK = 0x186A0
        private const val MAX_FILE = 32 * 1024 * 1024
        private val MIN_WAIT: Duration = 5.seconds
    }
}
