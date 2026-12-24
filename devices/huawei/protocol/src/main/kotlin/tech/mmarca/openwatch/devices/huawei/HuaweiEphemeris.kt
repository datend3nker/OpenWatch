package tech.mmarca.openwatch.devices.huawei

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * A package of satellite assistance data for a watch's GPS, in the layout other free tools write
 * it (a zip): `time`, when it was made (epoch milliseconds, as text); `ephemeris_config.json`,
 * for each kind of data a watch asks for by its tag, the version, a folder and the files; and the
 * files under their folder.
 */
public class HuaweiEphemerisPackage(
    public val madeAtMillis: Long,
    public val entries: Map<String, Entry>,
    private val files: Map<String, ByteArray>,
) {
    /** One kind of data: its version, the folder it lies in, and its files' names. */
    public class Entry(public val version: Int, public val folder: String, public val files: List<String>)

    /** The entry for [tag]; a precise-ionosphere tag finds the entry whose tag has the same kind, as its tags carry more. */
    public fun entry(tag: String): Entry? =
        entries[tag] ?: if (PRECISE_IONOSPHERE in tag) entries.entries.firstOrNull { PRECISE_IONOSPHERE in it.key }?.value else null

    public fun file(entry: Entry, name: String): ByteArray? = files["${entry.folder}/$name"]

    public companion object {
        private const val PRECISE_IONOSPHERE = "HW_PRECSION_ION"
        private const val MAX_ENTRY = 8 * 1024 * 1024

        /** The package in [zip]; null for one without its time, its configuration, or a file the configuration names. */
        public fun read(zip: ByteArray): HuaweiEphemerisPackage? = runCatching {
            val content = HashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(zip)).use { input ->
                while (true) {
                    val item = input.nextEntry ?: break
                    if (!item.isDirectory) content[item.name] = input.readCapped() ?: return null
                }
            }
            val madeAt = content.remove("time")?.toString(Charsets.UTF_8)?.trim()?.toLongOrNull() ?: return null
            val config = content.remove("ephemeris_config.json")?.toString(Charsets.UTF_8)?.let(HuaweiJson::parseObject) ?: return null
            val entries = config.mapNotNull { (tag, value) ->
                val fields = value as? Map<*, *> ?: return@mapNotNull null
                val version = (fields["ver"] as? Number)?.toInt() ?: return@mapNotNull null
                val folder = (fields["uuid"] as? String)?.takeIf(String::isNotEmpty) ?: return@mapNotNull null
                val names = (fields["files"] as? List<*>)?.mapNotNull { it as? String }?.takeIf(List<String>::isNotEmpty) ?: return@mapNotNull null
                if (names.any { "$folder/$it" !in content }) return null
                tag.toString() to Entry(version, folder, names)
            }.toMap()
            HuaweiEphemerisPackage(madeAt, entries, content).takeIf { entries.isNotEmpty() }
        }.getOrNull()

        private fun ZipInputStream.readCapped(): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = read(buffer)
                if (read < 0) break
                out.write(buffer, 0, read)
                if (out.size() > MAX_ENTRY) return null
            }
            return out.toByteArray()
        }
    }
}

/**
 * The watch's questions for satellite assistance data, and the phone's answers, as the vendor's
 * app gives them. The watch asks (0x1F 01); the phone says it has data and asks which kind and
 * version the watch wants (02), and says whether it has that (03: 2 still working on it, 3 ready, 4
 * an error). The watch then leads the transfer on service 0x1C: the list of files (01), its terms (02: the unit size and the
 * most a request covers), each file's size and checksum (03), each part of a file (04, answered with
 * the part in numbered units, 05), and the end (06).
 */
public object HuaweiEphemeris {
    public const val SERVICE: Int = 0x1F
    public const val OPERATION: Int = 0x01
    public const val CONSULT: Int = 0x02
    public const val STATUS: Int = 0x03

    public const val FILES: Int = 0x1C
    public const val LIST: Int = 0x01
    public const val TERMS: Int = 0x02
    public const val FILE_INFO: Int = 0x03
    public const val PART: Int = 0x04
    public const val UNIT: Int = 0x05
    public const val DONE: Int = 0x06

    public const val OK: Int = 100_000
    public const val REFUSED: Int = 100_001

    /** What the watch's question asks for: a new download. */
    public const val DOWNLOAD: Int = 1

    public const val WORKING: Int = 2
    public const val READY: Int = 3
    public const val NONE: Int = 4

    /** The kind of transfer this answers: files named by the kind of data. */
    public const val NAMED_FILES: Int = 1

    /** The watch's question: its operation; null for one that does not read. */
    public fun operation(body: HuaweiTlv): Int? = body.child(0x81)?.byte(0x02)

    public fun answer(code: Int): HuaweiTlv = huaweiTlv { int(0x7F, code) }

    public fun consult(): HuaweiTlv = huaweiTlv { child(0x81) {} }

    /** The kind of data the watch wants, by its tag, and the version: from the answer to [consult]. */
    public fun wanted(answer: HuaweiTlv): Pair<String, Int>? {
        val fields = answer.child(0x81) ?: return null
        val tag = fields.string(0x06) ?: return null
        return tag to (fields.byte(0x05) ?: return null)
    }

    /** How often the watch wants to hear that the phone is still working on it ([WORKING]), in seconds: from the answer to [consult]. */
    public fun consultSeconds(answer: HuaweiTlv): Int? = answer.child(0x81)?.byte(0x04)

    public fun status(status: Int): HuaweiTlv = huaweiTlv { byte(0x01, status) }

    public fun fileList(names: List<String>): HuaweiTlv = huaweiTlv { string(0x01, names.joinToString(";")) }

    /** The watch's terms: the size of a unit, and the most one request for a part covers. */
    public class Terms(public val unitSize: Int, public val maxPart: Int, public val kind: Int)

    public fun terms(body: HuaweiTlv): Terms? {
        if ((body.int(0x7F) ?: 0) != 0) return null
        val unit = body.int(0x03)?.takeIf { it > 0 } ?: return null
        return Terms(unit, body.int(0x04)?.takeIf { it > 0 } ?: unit, body.byte(0x06) ?: 0)
    }

    public fun fileInfo(file: ByteArray): HuaweiTlv = huaweiTlv {
        int(0x02, file.size)
        short(0x03, HuaweiFrames.crc16(file))
    }

    /** The name the watch keeps a file under: a hash of its address, then the file's name. */
    public fun storedName(address: String, name: String): String =
        MessageDigest.getInstance("SHA-256").digest(address.uppercase().replace(":", "").toByteArray()).joinToString("") { "%02X".format(it) } + name

    public fun partAnswer(storedName: String, offset: Int): HuaweiTlv = huaweiTlv {
        int(0x7F, OK)
        string(0x02, storedName)
        int(0x03, offset)
    }

    /** The part of [file] from [offset], as much as [terms] allow, in units each led by its number. */
    public fun units(file: ByteArray, offset: Int, terms: Terms): List<ByteArray> {
        val end = minOf(file.size, offset + terms.maxPart)
        return (offset until end step terms.unitSize).mapIndexed { index, from ->
            byteArrayOf(index.toByte()) + file.copyOfRange(from, minOf(end, from + terms.unitSize))
        }
    }
}
