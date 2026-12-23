package tech.mmarca.openwatch.devices.huawei

/** What the band sent does not read as its protocol, or it refused what it was asked. */
public open class HuaweiProtocolException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** One tagged value. */
public class HuaweiTlvEntry(public val tag: Int, public val value: ByteArray)

/**
 * A message's body: tagged values in order. A tag is one byte, a length is a number of seven
 * bits a byte with the highest first and every byte but the last flagged, and the same tag may
 * come more than once. A value may itself be a body (by convention a tag with its top bit set),
 * which the reader asks for with [child]: nothing in the bytes says so.
 *
 * Numbers are big-endian.
 */
public class HuaweiTlv(public val entries: List<HuaweiTlvEntry> = emptyList()) {

    public operator fun contains(tag: Int): Boolean = entries.any { it.tag == tag }

    /** The first value under [tag]. */
    public fun bytes(tag: Int): ByteArray? = entries.firstOrNull { it.tag == tag }?.value

    /** Every value under [tag], in order. */
    public fun all(tag: Int): List<ByteArray> = entries.filter { it.tag == tag }.map { it.value }

    /** A value's first byte, unsigned. */
    public fun byte(tag: Int): Int? = bytes(tag)?.firstOrNull()?.let { it.toInt() and 0xFF }

    public fun bool(tag: Int): Boolean? = byte(tag)?.let { it == 1 }

    /** A value of one, two or four bytes as a number; the four-byte one signed, as the band means it. */
    public fun int(tag: Int): Int? {
        val value = bytes(tag) ?: return null
        if (value.isEmpty() || value.size > 4) return null
        return value.fold(0) { number, byte -> (number shl 8) or (byte.toInt() and 0xFF) }
    }

    /** A value of up to eight bytes as a number. */
    public fun long(tag: Int): Long? {
        val value = bytes(tag) ?: return null
        if (value.isEmpty() || value.size > 8) return null
        return value.fold(0L) { number, byte -> (number shl 8) or (byte.toLong() and 0xFF) }
    }

    public fun string(tag: Int): String? = bytes(tag)?.toString(Charsets.UTF_8)

    /** The first value under [tag] read as a body. */
    public fun child(tag: Int): HuaweiTlv? = bytes(tag)?.let(::parse)

    /** Every value under [tag] read as a body. */
    public fun children(tag: Int): List<HuaweiTlv> = all(tag).map(::parse)

    /**
     * The tags and the sizes of their values, never a value, for a log: `81{02:1,03:4},7f:4`. A tag
     * with its top bit set shows the body inside it, where its value reads as one.
     */
    public fun layout(): String = entries.joinToString(",") { entry ->
        val inner = if (entry.tag and 0x80 != 0) runCatching { parse(entry.value) }.getOrNull()?.takeIf { it.entries.isNotEmpty() } else null
        if (inner != null) "%02x{%s}".format(entry.tag, inner.layout()) else "%02x:%d".format(entry.tag, entry.value.size)
    }

    public fun encode(): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        for (entry in entries) {
            out.write(entry.tag)
            out.write(encodeLength(entry.value.size))
            out.write(entry.value)
        }
        return out.toByteArray()
    }

    public companion object {

        /**
         * Reads [length] bytes of [bytes] from [offset]. A lone zero byte where a tag would be
         * the last byte is skipped: a body the band sealed may end in one.
         */
        public fun parse(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): HuaweiTlv {
            val end = offset + length
            if (offset < 0 || length < 0 || end > bytes.size) throw HuaweiProtocolException("a body past its buffer")
            val entries = ArrayList<HuaweiTlvEntry>()
            var at = offset
            while (at < end) {
                val tag = bytes[at++].toInt() and 0xFF
                if (at == end && tag == 0) break
                var size = 0
                while (true) {
                    if (at >= end) throw HuaweiProtocolException("a value's length runs past its body")
                    val byte = bytes[at++].toInt()
                    size = (size shl 7) or (byte and 0x7F)
                    if (byte and 0x80 == 0) break
                    if (size > MAX_VALUE) throw HuaweiProtocolException("a value's length is out of range")
                }
                if (size > end - at) throw HuaweiProtocolException("a value runs past its body")
                entries += HuaweiTlvEntry(tag, bytes.copyOfRange(at, at + size))
                at += size
            }
            return HuaweiTlv(entries)
        }

        /** A length as the band writes it: seven bits a byte, the highest first, all but the last flagged. */
        public fun encodeLength(length: Int): ByteArray {
            require(length >= 0) { "a length is not negative" }
            var size = 1
            var rest = length ushr 7
            while (rest != 0) {
                size++
                rest = rest ushr 7
            }
            val out = ByteArray(size)
            var value = length
            out[size - 1] = (value and 0x7F).toByte()
            for (index in size - 2 downTo 0) {
                value = value ushr 7
                out[index] = ((value and 0x7F) or 0x80).toByte()
            }
            return out
        }

        /** Far above any message the band sends; a length beyond it is a damaged frame. */
        private const val MAX_VALUE = 64 * 1024 * 1024
    }
}

/** Builds a body, value by value, in the order written. */
public class HuaweiTlvBuilder {
    private val entries = ArrayList<HuaweiTlvEntry>()

    /** A tag with no value, which is how the band is asked for a field. */
    public fun empty(tag: Int): HuaweiTlvBuilder = bytes(tag, EMPTY)

    public fun byte(tag: Int, value: Int): HuaweiTlvBuilder = bytes(tag, byteArrayOf(value.toByte()))

    public fun bool(tag: Int, value: Boolean): HuaweiTlvBuilder = byte(tag, if (value) 1 else 0)

    public fun short(tag: Int, value: Int): HuaweiTlvBuilder =
        bytes(tag, byteArrayOf((value shr 8).toByte(), value.toByte()))

    public fun int(tag: Int, value: Int): HuaweiTlvBuilder =
        bytes(tag, byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte()))

    public fun long(tag: Int, value: Long): HuaweiTlvBuilder =
        bytes(tag, ByteArray(8) { (value shr (8 * (7 - it))).toByte() })

    public fun string(tag: Int, value: String): HuaweiTlvBuilder = bytes(tag, value.toByteArray(Charsets.UTF_8))

    public fun bytes(tag: Int, value: ByteArray): HuaweiTlvBuilder {
        entries += HuaweiTlvEntry(tag and 0xFF, value)
        return this
    }

    public fun child(tag: Int, value: HuaweiTlv): HuaweiTlvBuilder = bytes(tag, value.encode())

    public fun child(tag: Int, build: HuaweiTlvBuilder.() -> Unit): HuaweiTlvBuilder = child(tag, huaweiTlv(build))

    public fun build(): HuaweiTlv = HuaweiTlv(entries.toList())

    private companion object {
        val EMPTY = ByteArray(0)
    }
}

public fun huaweiTlv(build: HuaweiTlvBuilder.() -> Unit): HuaweiTlv = HuaweiTlvBuilder().apply(build).build()
