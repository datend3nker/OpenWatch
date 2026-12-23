package tech.mmarca.openwatch.devices.huawei

import kotlin.time.Duration.Companion.seconds

/** One entry of a dictionary series: its span in milliseconds since 1970 and its values by their numbers. */
public class HuaweiDictionaryEntry(
    public val startMillis: Long,
    public val endMillis: Long,
    public val modifiedMillis: Long,
    /** Each value the entry holds, a number (from eight bytes of a double, or four of a float) or text. */
    public val numbers: Map<Int, Double>,
    public val texts: Map<Int, String>,
)

/**
 * The band's dictionary series (HRV, emotions, sleep apnea, altitude, blood pressure and the
 * like), asked for one class at a time over P2P from the band's file-sync app: entries changed
 * from a time on, a batch at a time, until a batch comes back empty.
 */
public class HuaweiDictionarySync(private val p2p: HuaweiP2P) {

    /** Whether the band's file-sync app listens. */
    public suspend fun available(): Boolean = p2p.ping(PACKAGE) == HuaweiP2P.LISTENING

    /**
     * The entries of [dictionaryClass] from [fromMillis] to [toMillis], oldest first, handed to
     * [onBatch] a batch at a time as the band sends them, so what came is kept when the link drops
     * part-way. Stops at [MAX_BATCHES] or at an empty batch. False when the band went silent
     * ([BATCH_WAIT]) or sent what is no batch.
     */
    public suspend fun batches(
        dictionaryClass: Int,
        fromMillis: Long,
        toMillis: Long,
        onBatch: suspend (List<HuaweiDictionaryEntry>) -> Unit,
    ): Boolean {
        var from = fromMillis
        repeat(MAX_BATCHES) {
            val answer = p2p.request(MODULE, PACKAGE, LOCAL_FINGERPRINT, FINGERPRINT, request(dictionaryClass, from, toMillis), BATCH_WAIT) ?: return false
            val batch = parse(answer, dictionaryClass) ?: return false
            if (batch.isEmpty()) return true
            onBatch(batch)
            val last = newest(batch)
            if (last + 1 <= from) return true
            from = last + 1
        }
        return true
    }

    /** Every batch of [batches] as one list; what came before the band went silent, if it did. */
    public suspend fun entries(dictionaryClass: Int, fromMillis: Long, toMillis: Long): List<HuaweiDictionaryEntry> {
        val all = ArrayList<HuaweiDictionaryEntry>()
        batches(dictionaryClass, fromMillis, toMillis) { all += it }
        return all
    }

    public companion object {
        public const val MODULE: String = "hw.unitedevice.datadictionarysync"
        public const val PACKAGE: String = "hw.watch.health.filesync"
        public const val FINGERPRINT: String = "SystemApp"
        public const val LOCAL_FINGERPRINT: String = "UniteDeviceManagement"

        public const val HRV_CLASS: Int = 500044
        public const val HRV_RMSSD: Int = 500044831
        public const val EMOTION_CLASS: Int = 500031
        public const val EMOTION_STATUS: Int = 500031195
        public const val EMOTION_VALENCE: Int = 500031347
        public const val EMOTION_AROUSAL: Int = 500031842
        public const val APNEA_CLASS: Int = 500002
        public const val APNEA_LEVEL: Int = 500002847

        /** The barometer's altitude through the day, in metres. */
        /** The band's checks of the pulse's rhythm: its finding, and when it was saved where the entry has no start. */
        public const val ARRHYTHMIA_CLASS: Int = 500007
        public const val ARRHYTHMIA_FINDING: Int = 2200
        public const val ARRHYTHMIA_SAVED: Int = 500007278
        public const val ALTITUDE_CLASS: Int = 200003
        public const val ALTITUDE_METRES: Int = 200003586

        /** The readings of a watch with a cuff (a WATCH D2 or D3): the pressures in mmHg, and the pulse counted with them. */
        public const val BLOOD_PRESSURE_CLASS: Int = 10002
        public const val BLOOD_PRESSURE_SYSTOLIC: Int = 2006
        public const val BLOOD_PRESSURE_DIASTOLIC: Int = 2007
        public const val BLOOD_PRESSURE_PULSE: Int = 10002537

        private const val MAX_BATCHES = 100

        /**
         * How long a batch is waited for. A band gathers a batch before it answers, and the first
         * one of a month of altitudes takes it longer than a request's usual wait.
         */
        private val BATCH_WAIT = 30.seconds

        /** The newest moment [batch] holds: where the next one is asked from. */
        public fun newest(batch: List<HuaweiDictionaryEntry>): Long = batch.maxOf { maxOf(it.endMillis, it.modifiedMillis, it.startMillis) }

        /** The request: a type byte (1, tagged values), then the class, the range and a flag the vendor's app sends. */
        internal fun request(dictionaryClass: Int, fromMillis: Long, toMillis: Long): ByteArray = byteArrayOf(1) + huaweiTlv {
            byte(0x01, 1)
            bytes(0x02, minimal(dictionaryClass))
            long(0x05, fromMillis)
            long(0x06, toMillis)
            byte(0x0D, 1)
        }.encode()

        /** The class as few big-endian bytes as hold it. */
        public fun minimal(value: Int): ByteArray {
            if (value in 0..255) return byteArrayOf(value.toByte())
            var bytes = 0
            var rest = value
            while (rest != 0) {
                bytes++
                rest = rest ushr 8
            }
            return ByteArray(bytes) { (value ushr (8 * (bytes - 1 - it))).toByte() }
        }

        /** A big-endian double of eight bytes, or float of four (the altitude comes as either); null for another size. */
        private fun number(bits: ByteArray): Double? {
            val raw = bits.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 0xFF) }
            return when (bits.size) {
                8 -> java.lang.Double.longBitsToDouble(raw)
                4 -> java.lang.Float.intBitsToFloat(raw.toInt()).toDouble()
                else -> null
            }
        }

        /** A batch of [dictionaryClass]: entries in containers, each its span and its values; null for an answer that is not one. */
        internal fun parse(answer: ByteArray, dictionaryClass: Int): List<HuaweiDictionaryEntry>? {
            if (answer.isEmpty() || answer[0].toInt() != 1) return null
            val body = runCatching { HuaweiTlv.parse(answer, 1) }.getOrNull() ?: return null
            if (body.int(0x02) != dictionaryClass) return null
            if (body.int(0x01) != 1) return emptyList()
            return body.children(0x83).flatMap { block ->
                block.children(0x84).mapNotNull { item ->
                    val start = item.long(0x05) ?: return@mapNotNull null
                    val numbers = HashMap<Int, Double>()
                    val texts = HashMap<Int, String>()
                    for (group in item.children(0x87)) {
                        for (value in group.children(0x88)) {
                            val id = value.int(0x09) ?: continue
                            value.bytes(0x0A)?.let(::number)?.let { numbers[id] = it }
                            value.string(0x0B)?.let { texts[id] = it }
                        }
                    }
                    HuaweiDictionaryEntry(start, item.long(0x06) ?: start, item.long(0x0C) ?: 0, numbers, texts)
                }
            }
        }
    }
}
