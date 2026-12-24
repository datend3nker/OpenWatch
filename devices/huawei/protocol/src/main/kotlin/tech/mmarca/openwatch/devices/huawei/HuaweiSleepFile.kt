package tech.mmarca.openwatch.devices.huawei

/** A band's sleep stage, as it codes each minute of a night. */
public enum class HuaweiSleepStage(public val code: Int) {
    LIGHT(1),
    REM(2),
    DEEP(3),
    AWAKE(4),

    /** A minute of a nap, which the band does not stage. */
    NAP(5),
}

/** A run of minutes in one stage, from [startEpochSecond] for [minutes]. */
public class HuaweiSleepSpan(public val startEpochSecond: Long, public val minutes: Int, public val stage: HuaweiSleepStage)

/**
 * One night (or nap) as the band summed it up and staged it. Times are seconds since 1970; a
 * figure the band did not give is null.
 */
public class HuaweiSleepNight(
    /** The record's own start and end, which name it. */
    public val recordStart: Long,
    public val recordEnd: Long,
    public val bedTime: Long?,
    public val fallAsleepTime: Long?,
    public val wakeupTime: Long?,
    public val risingTime: Long?,
    public val sleepScore: Int?,
    public val sleepLatencyMinutes: Int?,
    public val sleepEfficiency: Int?,
    public val wakeCount: Int?,
    public val minHeartRate: Int?,
    public val maxHeartRate: Int?,
    public val averageBreathRate: Int?,
    public val minOxygenSaturation: Double?,
    public val maxOxygenSaturation: Double?,
    /** The respiratory disturbance index, how often breathing faltered an hour. */
    public val disturbanceIndex: Int?,
    public val spans: List<HuaweiSleepSpan>,
) {
    /** Whether every staged minute is a nap's. */
    public val isNap: Boolean get() = spans.isNotEmpty() && spans.all { it.stage == HuaweiSleepStage.NAP }
}

/**
 * A sequence file of the sleep series (dictionary 700013): a 32-byte header, then records, each
 * a 32-byte header of its own, a summary (tagged values naming each figure by its number in the
 * series) and the details (the stages, eight bytes a run: its seconds, little-endian, and its
 * stage). All else is big-endian.
 */
public object HuaweiSleepFile {

    /**
     * The nights in [file]. The stages start at the bed time when the band keeps one and
     * [bedTimeFirst] (it says so with an ability bit), at the time it fell asleep otherwise.
     */
    public fun nights(file: ByteArray, bedTimeFirst: Boolean): List<HuaweiSleepNight> {
        if (file.size < HEADER) return emptyList()
        val fileType = short(file, 8)
        val nights = ArrayList<HuaweiSleepNight>()
        var at = HEADER
        while (file.size - at >= HEADER) {
            val start = int(file, at).toLong() and 0xFFFFFFFFL
            val end = int(file, at + 4).toLong() and 0xFFFFFFFFL
            val dataVersion = file[at + 8].toInt()
            val summaryType = file[at + 9].toInt()
            val summaryLength = short(file, at + 10)
            val detailLength = int(file, at + 12)
            at += HEADER
            var summary: ByteArray? = null
            if (dataVersion == 1) {
                if (file.size - at < summaryLength) break
                summary = file.copyOfRange(at, at + summaryLength)
                at += summaryLength
            }
            var details: ByteArray? = null
            if (detailLength in 1..MAX_DETAILS) {
                if (file.size - at < detailLength) break
                details = file.copyOfRange(at, at + detailLength)
                at += detailLength
            }
            if (summary == null || summaryType != SUMMARY_TLV || fileType == 2) continue
            night(start, end, figures(summary), details, bedTimeFirst)?.let(nights::add)
        }
        return nights
    }

    private fun night(start: Long, end: Long, figures: Map<Int, Figure>, details: ByteArray?, bedTimeFirst: Boolean): HuaweiSleepNight? {
        fun long(id: Int) = figures[id]?.long?.takeIf { it >= 0 }
        fun int(id: Int, max: Long = Int.MAX_VALUE.toLong()) = figures[id]?.long?.takeIf { it in 0..max }?.toInt()
        fun double(id: Int) = figures[id]?.double?.takeIf { it >= 0 }
        // A night whose summary the band marks invalid carries figures it made up.
        val valid = (long(VALID_DATA) ?: -1L) != -1L
        val fallAsleep = long(FALL_ASLEEP)
        val bed = long(BED_TIME).takeIf { valid }
        val stagesFrom = (if (bedTimeFirst && valid && bed != null) bed else fallAsleep) ?: return null
        return HuaweiSleepNight(
            recordStart = start,
            recordEnd = end,
            bedTime = bed,
            fallAsleepTime = fallAsleep,
            wakeupTime = long(WAKEUP),
            risingTime = long(RISING).takeIf { valid },
            sleepScore = int(SLEEP_SCORE, 100).takeIf { valid },
            sleepLatencyMinutes = int(LATENCY).takeIf { valid },
            sleepEfficiency = int(EFFICIENCY, 100).takeIf { valid },
            wakeCount = int(WAKE_COUNT),
            minHeartRate = int(MIN_HEART_RATE, 255)?.takeIf { it > 0 },
            maxHeartRate = int(MAX_HEART_RATE, 255)?.takeIf { it > 0 },
            averageBreathRate = int(AVERAGE_BREATH, 80)?.takeIf { it > 0 },
            minOxygenSaturation = double(MIN_SPO2)?.takeIf { it in 1.0..100.0 },
            maxOxygenSaturation = double(MAX_SPO2)?.takeIf { it in 1.0..100.0 },
            disturbanceIndex = int(RDI, 100),
            spans = details?.let { spans(it, stagesFrom / MINUTE * MINUTE) } ?: emptyList(),
        )
    }

    /** The runs of stages from [startEpochSecond], a whole number of minutes each; runs that do not read are skipped. */
    internal fun spans(details: ByteArray, startEpochSecond: Long): List<HuaweiSleepSpan> {
        if (details.size % 4 != 0) return emptyList()
        val spans = ArrayList<HuaweiSleepSpan>()
        var time = startEpochSecond
        var at = 0
        while (details.size - at >= RUN) {
            val seconds = (details[at].toInt() and 0xFF) or ((details[at + 1].toInt() and 0xFF) shl 8) or
                ((details[at + 2].toInt() and 0xFF) shl 16) or ((details[at + 3].toInt() and 0xFF) shl 24)
            val stage = HuaweiSleepStage.entries.firstOrNull { it.code == details[at + 4].toInt() }
            at += RUN
            if (stage == null || seconds <= 0 || seconds % MINUTE.toInt() != 0) continue
            val minutes = seconds / MINUTE.toInt()
            if (minutes > MINUTES_A_DAY) continue
            spans += HuaweiSleepSpan(time, minutes, stage)
            time += minutes * MINUTE
        }
        return spans
    }

    /** A figure of the summary: its value as a number, read by its kind. */
    private class Figure(val long: Long?, val double: Double?)

    /** The summary's figures by their number in the series: containers of containers of three tagged values each. */
    private fun figures(summary: ByteArray): Map<Int, Figure> {
        val figures = HashMap<Int, Figure>()
        val outer = runCatching { HuaweiTlv.parse(summary) }.getOrNull() ?: return figures
        for (container in outer.entries.filter { it.tag and 0x80 != 0 }) {
            val inner = runCatching { HuaweiTlv.parse(container.value) }.getOrNull() ?: continue
            for (entry in inner.entries.filter { it.tag and 0x80 != 0 }) {
                val item = runCatching { HuaweiTlv.parse(entry.value) }.getOrNull() ?: continue
                val id = item.int(0x03) ?: continue
                val kind = item.int(0x04) ?: continue
                val value = item.bytes(0x05) ?: continue
                figures[id] = figure(kind, value)
            }
        }
        return figures
    }

    /** Kinds 1, 2 and 4 are whole numbers of up to four bytes, 3 up to eight, 6 an eight-byte double; 5 is text. */
    private fun figure(kind: Int, value: ByteArray): Figure {
        val whole = if (value.isEmpty() || value.size > 8) null else value.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 0xFF) }
        return when (kind) {
            1, 2, 4 -> {
                if (value.size > 4 || whole == null) return Figure(null, null)
                // Four bytes are a signed number; the band writes -1 (and -1.0f as BF800000) for none.
                val signed = if (value.size == 4) whole.toInt().toLong() else whole
                val none = value.size == 4 && whole == FLOAT_MINUS_ONE
                if (none) Figure(-1, -1.0) else Figure(signed, signed.toDouble())
            }
            3 -> Figure(whole, whole?.toDouble())
            6 -> if (value.size == 8 && whole != null) {
                val number = java.lang.Double.longBitsToDouble(whole)
                Figure(number.toLong(), number)
            } else {
                Figure(null, null)
            }
            else -> Figure(null, null)
        }
    }

    private fun int(bytes: ByteArray, at: Int): Int =
        ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)

    private fun short(bytes: ByteArray, at: Int): Int = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)

    private const val HEADER = 32
    private const val RUN = 8
    private const val SUMMARY_TLV = 2
    private const val MAX_DETAILS = 20 * 1024 * 1024
    private const val MINUTE = 60L
    private const val MINUTES_A_DAY = 1440
    private const val FLOAT_MINUS_ONE = 0xBF800000L

    /** The numbers of the night's figures in the sleep series, as the band names them. */
    public const val FALL_ASLEEP: Int = 700013686
    public const val BED_TIME: Int = 700013298
    public const val RISING: Int = 700013973
    public const val WAKEUP: Int = 700013156
    public const val VALID_DATA: Int = 700013786
    public const val SLEEP_SCORE: Int = 700013245
    public const val LATENCY: Int = 700013713
    public const val EFFICIENCY: Int = 700013232
    public const val MIN_HEART_RATE: Int = 700013436
    public const val MAX_HEART_RATE: Int = 700013502
    public const val MIN_SPO2: Int = 700013340
    public const val MAX_SPO2: Int = 700013026
    public const val AVERAGE_BREATH: Int = 700013886
    public const val RDI: Int = 700013759
    public const val WAKE_COUNT: Int = 700013635
}
