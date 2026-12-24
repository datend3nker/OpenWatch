package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Where an uploaded file goes on the band when an app there takes it, and how the two apps know each other. */
public class HuaweiUploadTarget(
    public val sourcePackage: String,
    public val destinationPackage: String,
    public val sourceFingerprint: String,
    public val destinationFingerprint: String,
)

/** A file for the band: its name there, its kind ([HuaweiFileUpload.WATCH_FACE] and the rest) and its bytes. */
public class HuaweiUploadFile(
    public val name: String,
    public val type: Int,
    public val bytes: ByteArray,
    /** A watch face's name and version, which the band reads from the file's name `name_version`. */
    public val watchFace: Pair<String, String>? = null,
    public val target: HuaweiUploadTarget? = null,
)

/** The band refused a file, or stopped taking it: its code, or null where it went silent. */
public class HuaweiUploadRefusedException(public val code: Int?) : HuaweiProtocolException("the band refused the file (${code ?: "silent"})")

/**
 * Service 0x28, a file sent to the band. The phone names the file; from then the band leads:
 * it asks for the file's hash, says how it takes the data (its unit size, and whether sealed),
 * then asks for each piece by place and size, and says when it has it all. A piece goes in
 * units, each with the file's number, its index and its place, sealed as a whole unless the
 * band said otherwise.
 */
public class HuaweiFileUpload(private val link: HuaweiLink, private val wait: Duration = STEP_WAIT) {

    /** Sends [file]; [onProgress] hears the percent the band has. Throws [HuaweiUploadRefusedException] where it is refused. */
    public suspend fun upload(file: HuaweiUploadFile, onProgress: (Int) -> Unit = {}): Unit = coroutineScope {
        val inbox = Channel<HuaweiPacket>(Channel.UNLIMITED)
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.collect { if (it.serviceId == SERVICE) inbox.trySend(it) }
        }
        try {
            val answer = link.request(SERVICE, INFO, info(file)).tlv()
            answer.int(0x7F)?.takeIf { it != OK }?.let { throw HuaweiUploadRefusedException(it) }
            Transfer(file, inbox, onProgress).run()
        } finally {
            listening.cancel()
        }
    }

    private inner class Transfer(
        private val file: HuaweiUploadFile,
        private val inbox: Channel<HuaweiPacket>,
        private val onProgress: (Int) -> Unit,
    ) {
        private var fileId = 0
        private var unitSize = 0
        private var sealed = true

        suspend fun run() {
            while (true) {
                val packet = withTimeoutOrNull(wait) { inbox.receive() } ?: throw HuaweiUploadRefusedException(null)
                val body = packet.tlv()
                when (packet.commandId) {
                    HASH -> {
                        fileId = body.byte(0x01) ?: 0
                        link.send(SERVICE, HASH, huaweiTlv { byte(0x01, fileId); bytes(0x03, sha256(file.bytes)) })
                    }
                    CONSULT -> consult(body)
                    NEXT -> next(body)
                    RESULT -> {
                        link.send(SERVICE, RESULT, huaweiTlv { int(0x7F, OK); byte(0x01, fileId) })
                        onProgress(FULL)
                        return
                    }
                    FAILED -> throw HuaweiUploadRefusedException(body.int(0x7F))
                }
            }
        }

        private suspend fun consult(body: HuaweiTlv) {
            unitSize = body.int(0x05)?.takeIf { it > 0 } ?: throw HuaweiProtocolException("no unit size for the file")
            val plain = body.byte(0x09) == 1
            sealed = !plain && link.isSealed
            link.send(SERVICE, CONSULT, huaweiTlv {
                int(0x7F, OK)
                byte(0x01, fileId)
                if (plain) byte(0x09, 1)
            })
        }

        private suspend fun next(body: HuaweiTlv) {
            val from = body.int(0x02) ?: 0
            val size = body.int(0x03) ?: 0
            if (from < 0 || size <= 0 || from + size > file.bytes.size) throw HuaweiProtocolException("the band asked for bytes the file does not have")
            onProgress((from.toLong() * FULL / file.bytes.size).toInt())
            for (unit in units(file.bytes, from, size, unitSize, fileId)) link.sendRaw(SERVICE, CHUNK, unit, sealed)
        }
    }

    public companion object {
        public const val SERVICE: Int = 0x28
        public const val INFO: Int = 0x02
        public const val HASH: Int = 0x03
        public const val CONSULT: Int = 0x04
        public const val NEXT: Int = 0x05
        public const val CHUNK: Int = 0x06
        public const val RESULT: Int = 0x07
        public const val FAILED: Int = 0x08

        public const val WATCH_FACE: Int = 1
        public const val MUSIC: Int = 2
        public const val BACKGROUND: Int = 3
        public const val APP: Int = 6
        public const val FIRMWARE_OR_DATA: Int = 7

        private const val OK = 100_000
        private const val FULL = 100
        private val STEP_WAIT: Duration = 30.seconds

        public fun info(file: HuaweiUploadFile): HuaweiTlv = huaweiTlv {
            string(0x01, file.name)
            int(0x02, file.bytes.size)
            byte(0x03, file.type)
            file.watchFace?.let { (name, version) ->
                string(0x05, name)
                string(0x06, version)
            }
            file.target?.let {
                string(0x08, it.sourcePackage)
                string(0x09, it.destinationPackage)
                empty(0x0A)
                string(0x0B, it.sourceFingerprint)
                string(0x0C, it.destinationFingerprint)
            }
        }

        /** The piece of [bytes] the band asked for, in units: the file's number, the unit's index, its place in the file, its bytes. */
        public fun units(bytes: ByteArray, from: Int, size: Int, unitSize: Int, fileId: Int): List<ByteArray> {
            val units = ArrayList<ByteArray>()
            var place = from
            var index = 0
            while (place < from + size) {
                val length = minOf(unitSize, from + size - place)
                units += ByteBuffer.allocate(UNIT_HEADER + length)
                    .put(fileId.toByte())
                    .put(index.toByte())
                    .putInt(place)
                    .put(bytes, place, length)
                    .array()
                place += length
                index++
            }
            return units
        }

        private const val UNIT_HEADER = 6

        private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    }
}
