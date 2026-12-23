package tech.mmarca.openwatch.devices.huawei

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The kinds of file a band hands over on its newer file service, by the number it knows each by. */
public enum class HuaweiFileType(public val code: Int) {
    SLEEP_STATE(0x0E),
    SLEEP_DATA(0x0F),
    RRI(0x10),
    GPS(0x11),
    PDR(0x12),
    SEQUENCE_DATA(0x16),
    ECG(0x18),
}

/**
 * The band's newer file service (service 0x2C): a file asked for by name, kind and time range,
 * which the band then streams in blocks.
 *
 * The band answers the request with the file's number and size, and the transfer's terms with
 * the size of a block and whether a block's request travels unsealed. Each block is asked for by
 * its offset and size, and comes as data messages of the band's own accord, each with the
 * file's number and the offset it starts at. The transfer is closed with a status.
 */
public class HuaweiFileDownload(private val link: HuaweiLink) {

    /**
     * The file [name] of [type] for [startEpochSecond] to [endEpochSecond], or an empty array
     * when the band has none. [dictionary] names the series a sequence file holds.
     */
    public suspend fun download(
        name: String,
        type: HuaweiFileType,
        startEpochSecond: Long,
        endEpochSecond: Long,
        dictionary: Int = 0,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): ByteArray {
        val opened = link.request(
            SERVICE,
            INIT,
            huaweiTlv {
                string(0x01, name)
                byte(0x02, type.code)
                int(0x05, startEpochSecond.toInt())
                int(0x06, endEpochSecond.toInt())
                if (dictionary > 0 && type == HuaweiFileType.SEQUENCE_DATA) int(0x0C, dictionary)
            },
        ).tlv()
        val fileId = opened.byte(0x03) ?: return ByteArray(0)
        // A size of -1 comes with an error: the band has nothing for that range.
        val size = opened.int(0x04)?.takeIf { it > 0 } ?: return ByteArray(0)
        if (size > MAX_FILE) throw HuaweiProtocolException("a file larger than any a band holds")
        val terms = link.request(
            SERVICE,
            INFO,
            huaweiTlv {
                byte(0x01, fileId)
                empty(0x02)
                empty(0x03)
                empty(0x04)
                empty(0x05)
            },
        ).tlv()
        val maxBlock = terms.int(0x04)?.takeIf { it > 0 } ?: throw HuaweiProtocolException("a transfer without its block size")
        val sealed = terms.bool(0x05) != true
        val wait = maxOf((terms.byte(0x02) ?: 0).seconds, MIN_WAIT)
        val file = receive(fileId, size, maxBlock, sealed, wait, dictionary, onProgress)
        link.send(SERVICE, COMPLETE, huaweiTlv {
            byte(0x01, fileId)
            byte(0x02, STATUS_OK)
        })
        return file
    }

    private suspend fun receive(
        fileId: Int,
        size: Int,
        maxBlock: Int,
        sealed: Boolean,
        wait: Duration,
        dictionary: Int,
        onProgress: (Int, Int) -> Unit,
    ): ByteArray = coroutineScope {
        val blocks = Channel<HuaweiPacket>(Channel.UNLIMITED)
        // Listening before the first request, so no block is missed.
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.filter { it.isOf(SERVICE, DATA) }.collect { blocks.send(it) }
        }
        try {
            val file = ByteArray(size)
            var have = 0
            while (have < size) {
                val blockStart = have
                val blockSize = minOf(size - have, maxBlock)
                link.send(
                    SERVICE,
                    BLOCK,
                    huaweiTlv {
                        byte(0x01, fileId)
                        int(0x02, blockStart)
                        int(0x03, blockSize)
                        // The series is named again only for a file the band numbered 0x16.
                        if (dictionary > 0 && fileId == HuaweiFileType.SEQUENCE_DATA.code) int(0x04, dictionary)
                    },
                    sealed = sealed,
                )
                while (have < blockStart + blockSize) {
                    val packet = withTimeoutOrNull(wait) { blocks.receive() }
                        ?: throw HuaweiTimeoutException("the band stopped sending its file")
                    val data = link.openRaw(packet.body)
                    if (data.size < BLOCK_HEADER) throw HuaweiProtocolException("a file block without its header")
                    if ((data[0].toInt() and 0xFF) != fileId) throw HuaweiProtocolException("a block of another file")
                    val offset = ((data[1].toInt() and 0xFF) shl 24) or ((data[2].toInt() and 0xFF) shl 16) or
                        ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF)
                    if (offset != have) throw HuaweiProtocolException("a file block out of order")
                    val take = minOf(data.size - BLOCK_HEADER, size - have)
                    data.copyInto(file, have, BLOCK_HEADER, BLOCK_HEADER + take)
                    have += take
                    onProgress(have, size)
                }
            }
            file
        } finally {
            listening.cancel()
        }
    }

    public companion object {
        public const val SERVICE: Int = 0x2C
        internal const val INIT = 0x01
        internal const val INFO = 0x03
        internal const val BLOCK = 0x04
        internal const val DATA = 0x05
        internal const val COMPLETE = 0x06
        internal const val STATUS_OK = 1

        /** The series of a sequence file that holds the nights' sleep. */
        public const val SLEEP_DICTIONARY: Int = 700013

        /** The file's number, the offset of the block's start (four bytes) and a byte not known. */
        private const val BLOCK_HEADER = 6

        private const val MAX_FILE = 32 * 1024 * 1024
        private val MIN_WAIT: Duration = 5.seconds
    }
}
