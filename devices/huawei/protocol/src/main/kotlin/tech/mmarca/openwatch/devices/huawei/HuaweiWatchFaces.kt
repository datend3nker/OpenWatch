package tech.mmarca.openwatch.devices.huawei

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** A face on the band: its file name and version there, whether it shows now, whether it came with the band, and its title. */
public data class HuaweiWatchFace(
    val fileName: String,
    val version: String,
    val current: Boolean,
    val factory: Boolean,
    val title: String?,
    /** A photo face, whose background is a picture the phone sends ([HuaweiPhotoFace]). */
    val photo: Boolean = false,
)

/** The band's screen in pixels, and the newest face format it takes. */
public data class HuaweiScreen(val width: Int, val height: Int, val maxVersion: String)

/**
 * A watch face file (`.hwt`): a zip with a `description.xml` (its title, the screen it is made
 * for and its version) and the face itself, in `com.huawei.watchface` (or Honor's), which is
 * either the face or a zip holding `watchface.bin`.
 */
public class HuaweiWatchFacePackage(public val title: String, public val screenCode: String, public val version: String, public val face: ByteArray) {

    /** Whether the face is made for [screen], by the screen code its description names. */
    public fun fits(screen: HuaweiScreen): Boolean = RESOLUTIONS[screenCode] == "${screen.height}*${screen.width}"

    /** The screen the face is made for, `height*width`, or null for a code not known. */
    public val madeFor: String? get() = RESOLUTIONS[screenCode]

    public companion object {
        /** Reads [bytes] as a watch face file; null for anything else. Entries past [MAX_ENTRY] bytes are not read. */
        public fun read(bytes: ByteArray): HuaweiWatchFacePackage? {
            val entries = unzip(bytes, setOf(DESCRIPTION, HUAWEI_FACE, HONOR_FACE)) ?: return null
            val description = entries[DESCRIPTION]?.let { String(it, Charsets.UTF_8).removePrefix("\uFEFF") } ?: return null
            val packed = entries[HUAWEI_FACE] ?: entries[HONOR_FACE] ?: return null
            val face = unzip(packed, setOf(FACE_BIN))?.get(FACE_BIN) ?: packed
            return HuaweiWatchFacePackage(
                title = element(description, "title").orEmpty(),
                screenCode = element(description, "screen") ?: return null,
                version = element(description, "version").orEmpty(),
                face = face,
            )
        }

        private fun element(xml: String, tag: String): String? =
            Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

        private fun unzip(bytes: ByteArray, wanted: Set<String>): Map<String, ByteArray>? = runCatching {
            val found = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name !in wanted) continue
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(BUFFER)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        if (out.size() > MAX_ENTRY) return@runCatching null
                    }
                    found[entry.name] = out.toByteArray()
                }
            }
            found.takeIf { it.isNotEmpty() }
        }.getOrNull()

        private const val DESCRIPTION = "description.xml"
        private const val HUAWEI_FACE = "com.huawei.watchface"
        private const val HONOR_FACE = "com.honor.watchface"
        private const val FACE_BIN = "watchface.bin"
        private const val BUFFER = 8192

        /** The most one entry of a face file may hold: faces run to a few megabytes. */
        public const val MAX_ENTRY: Int = 32 * 1024 * 1024

        /** The screen codes a face's description names, as `height*width`. */
        private val RESOLUTIONS: Map<String, String> = mapOf(
            "HWHD01" to "390*390", "HWHD02" to "454*454", "HWHD03" to "240*120", "HWHD04" to "160*80",
            "HWHD05" to "460*188", "HWHD06" to "456*280", "HWHD07" to "368*194", "HWHD08" to "320*320",
            "HWHD09" to "466*466", "HWHD10" to "360*320", "HWHD11" to "480*336", "HWHD12" to "240*240",
            "HWHD13" to "480*408", "HWHD14" to "482*286",
            "HNHD01" to "466*466", "HNHD02" to "368*194", "HNHD03" to "450*390", "HNHD04" to "454*454",
            "HNHD05" to "402*256", "QXHD01" to "402*256", "QXHD02" to "502*410",
        )
    }
}

/**
 * Service 0x27, the band's watch faces: its screen, the faces it has (with their titles), one
 * made current or deleted, and one installed over the file upload service, which the band
 * confirms when it has unpacked it.
 */
public class HuaweiWatchFaces(
    private val link: HuaweiLink,
    private val capabilities: HuaweiCapabilities,
    private val random: Random = Random.Default,
) {
    public val available: Boolean get() = capabilities.supports(SERVICE, PARAMS)

    public suspend fun screen(): HuaweiScreen {
        val body = link.request(SERVICE, PARAMS, huaweiTlv { for (tag in PARAM_TAGS) empty(tag) }).tlv()
        return HuaweiScreen(width = body.int(0x02) ?: 0, height = body.int(0x03) ?: 0, maxVersion = body.string(0x01).orEmpty())
    }

    public suspend fun list(): List<HuaweiWatchFace> {
        val body = link.request(SERVICE, LIST, huaweiTlv { empty(0x01); byte(0x06, OVERSEAS) }).tlv()
        val entries = body.child(0x81)?.children(0x82).orEmpty()
        val titles = if (entries.isEmpty()) emptyMap() else titles(entries.mapNotNull { it.string(0x03) })
        return entries.mapNotNull { entry ->
            val name = entry.string(0x03) ?: return@mapNotNull null
            val type = entry.byte(0x05) ?: 0
            HuaweiWatchFace(
                name, entry.string(0x04).orEmpty(), current = type and 1 != 0, factory = type and 2 != 0, title = titles[name],
                photo = type and PHOTO != 0,
            )
        }
    }

    public suspend fun activate(face: HuaweiWatchFace): Unit = operate(face.fileName, face.version, ACTIVATE)

    public suspend fun delete(face: HuaweiWatchFace): Unit = operate(face.fileName, face.version, DELETE)

    /**
     * Installs [face] under a new name, waits for the band to confirm it, and makes it current
     * where the band asks to. Throws [HuaweiUploadRefusedException] where the band refuses it.
     */
    public suspend fun install(face: HuaweiWatchFacePackage, onProgress: (Int) -> Unit = {}, confirmWait: Duration = CONFIRM_WAIT): Unit = coroutineScope {
        val name = "%09d".format(random.nextInt(NAMES))
        val confirmed = async(start = CoroutineStart.UNDISPATCHED) {
            link.unsolicited.first { it.isOf(SERVICE, CONFIRM) && it.tlv().string(0x01) == name }
        }
        try {
            HuaweiFileUpload(link).upload(
                HuaweiUploadFile("${name}_$VERSION", HuaweiFileUpload.WATCH_FACE, face.face, watchFace = name to VERSION),
                onProgress,
            )
            val confirm = withTimeoutOrNull(confirmWait) { confirmed.await() }?.tlv() ?: return@coroutineScope
            link.send(SERVICE, CONFIRM, huaweiTlv { string(0x01, name); string(0x02, VERSION); int(0x7F, OK) })
            if (confirm.byte(0x03) == MAKE_CURRENT) operate(name, VERSION, ACTIVATE)
        } finally {
            confirmed.cancel()
        }
    }

    private suspend fun titles(names: List<String>): Map<String, String> {
        if (!capabilities.supports(SERVICE, NAMES_INFO)) return emptyMap()
        val body = link.request(SERVICE, NAMES_INFO, huaweiTlv {
            byte(0x01, 1)
            child(0x82) { for (name in names) child(0x83) { string(0x04, name) } }
        }).tlv()
        return body.child(0x82)?.children(0x83).orEmpty().mapNotNull { entry ->
            val name = entry.string(0x04) ?: return@mapNotNull null
            entry.string(0x05)?.let { name to it }
        }.toMap()
    }

    private suspend fun operate(name: String, version: String, operation: Int) {
        link.request(SERVICE, OPERATE, huaweiTlv { string(0x01, name); string(0x02, version); byte(0x03, operation) })
    }

    public companion object {
        public const val SERVICE: Int = 0x27
        public const val PARAMS: Int = 0x01
        public const val LIST: Int = 0x02
        public const val OPERATE: Int = 0x03
        public const val CONFIRM: Int = 0x05
        public const val NAMES_INFO: Int = 0x06

        private const val ACTIVATE = 1
        private const val DELETE = 2
        private const val MAKE_CURRENT = 2

        /** The kind bit of a photo face. */
        private const val PHOTO = 0x20
        private const val OVERSEAS = 3
        private const val OK = 100_000
        private const val NAMES = 1_000_000_000
        private const val VERSION = "1.0.0"
        private val PARAM_TAGS = listOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x0E, 0x0F)
        private val CONFIRM_WAIT: Duration = 60.seconds
    }
}
