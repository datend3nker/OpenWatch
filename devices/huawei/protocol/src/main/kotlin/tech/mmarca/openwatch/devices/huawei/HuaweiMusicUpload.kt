package tech.mmarca.openwatch.devices.huawei

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A song for the watch: its file's name and bytes, and the title and artist the watch shows. */
public class HuaweiMusicTrack(public val fileName: String, public val title: String, public val artist: String, public val bytes: ByteArray) {
    public val extension: String get() = fileName.substringAfterLast('.', "").lowercase()
}

/** What the watch's music store says of itself: the formats it plays, and its songs, the most it keeps (null where not said). Its free space is in a unit not known, so not read. */
public class HuaweiMusicSpace(public val formats: List<String>, public val count: Int?, public val maxCount: Int?)

/**
 * Songs sent to a watch with music of its own (service 0x25, command 04 offered): its store asked
 * for its space and formats, each song sent as a music file (kind 2) under its file's name, and the
 * watch's question for a song's title and artist (09, by the file's name) answered while it goes.
 */
public class HuaweiMusicUpload(private val link: HuaweiLink, private val infoWait: Duration = INFO_WAIT) {

    public suspend fun space(): HuaweiMusicSpace {
        val body = link.request(SERVICE, PARAMS, huaweiTlv { empty(0x01); empty(0x02); empty(0x03) }).tlv()
        return HuaweiMusicSpace(
            formats = body.bytes(0x03)?.let(::formats).orEmpty(),
            count = body.int(0x05),
            maxCount = body.int(0x04),
        )
    }

    /** Sends [track]; throws [HuaweiUploadRefusedException] where the watch refuses the file. */
    public suspend fun send(track: HuaweiMusicTrack, onProgress: (Int) -> Unit = {}): Unit = coroutineScope {
        val asked = async(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.first { it.isOf(SERVICE, TRACK_INFO) && it.tlv().string(0x02) == track.fileName }
        }
        val answering = launch {
            val question = asked.await().tlv()
            link.send(SERVICE, TRACK_INFO, huaweiTlv {
                short(0x01, question.int(0x01) ?: 0)
                string(0x03, track.title)
                string(0x04, track.artist)
            })
        }
        try {
            HuaweiFileUpload(link).upload(HuaweiUploadFile(track.fileName, HuaweiFileUpload.MUSIC, track.bytes), onProgress)
            // The question may come once the file is in: it is waited for a little.
            withTimeoutOrNull(infoWait) { answering.join() }
        } finally {
            asked.cancel()
            answering.cancel()
        }
    }

    public companion object {
        public const val SERVICE: Int = 0x25
        public const val PARAMS: Int = 0x04
        public const val TRACK_INFO: Int = 0x09
        private val INFO_WAIT: Duration = 10.seconds

        /** The formats by bit, a byte after another while the top bit says another follows; the names are another port's reading. */
        private val FORMATS = listOf(
            listOf("mp3", "wav", "aac", "sbc", "msbc", "hwa", "cvsd"),
            listOf("pcm", "ape", "m4a", "flac", "opus", "ogg", "butt"),
            listOf("amr", "imy"),
        )

        public fun available(capabilities: HuaweiCapabilities): Boolean = capabilities.supports(SERVICE, PARAMS)

        public fun formats(bits: ByteArray): List<String> {
            val bytes = ArrayList<Int>()
            for (byte in bits) {
                val value = byte.toInt() and 0xFF
                bytes += value
                if (value and 0x80 == 0) break
            }
            return bytes.zip(FORMATS).flatMap { (value, names) -> names.filterIndexed { bit, _ -> value and (1 shl bit) != 0 } }
        }
    }
}
