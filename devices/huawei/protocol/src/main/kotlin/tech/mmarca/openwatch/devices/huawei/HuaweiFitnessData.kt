package tech.mmarca.openwatch.devices.huawei

/**
 * One minute of a band's day as it keeps it: what it counted and measured in the minute that
 * starts at [startEpochSecond]. A field the band did not fill is null.
 */
public class HuaweiActivityMinute(
    public val startEpochSecond: Long,
    public val steps: Int? = null,
    /** In calories, a thousandth of a kilocalorie. */
    public val calories: Int? = null,
    public val distanceMeters: Int? = null,
    public val heartRate: Int? = null,
    public val oxygenSaturation: Int? = null,
    /** The band's resting heart rate as it stood in this minute. */
    public val restingHeartRate: Int? = null,
)

/**
 * Service 7's day data: the band's minutes in frames, each a base time and the minutes after it.
 * The band says how many frames fall in a time range, then hands them out one by one.
 */
public class HuaweiFitnessData(private val link: HuaweiLink) {

    /** The minutes the band holds from [startEpochSecond] to [endEpochSecond], oldest first, each once. */
    public suspend fun minutes(startEpochSecond: Long, endEpochSecond: Long, onFrame: (Int, Int) -> Unit = { _, _ -> }): List<HuaweiActivityMinute> {
        val count = link.request(
            SERVICE,
            STEP_COUNT,
            huaweiTlv {
                empty(0x81)
                int(0x03, startEpochSecond.toInt())
                int(0x04, endEpochSecond.toInt())
            },
        ).tlv().child(0x81)?.int(0x02) ?: 0
        val minutes = ArrayList<HuaweiActivityMinute>()
        for (index in 0 until count) {
            val frame = link.request(SERVICE, STEP_FRAME, huaweiTlv { child(0x81) { short(0x02, index) } }).tlv()
            minutes += frame(frame)
            onFrame(index + 1, count)
        }
        return minutes.groupBy { it.startEpochSecond }.map { (_, same) -> same.last() }.sortedBy { it.startEpochSecond }
    }

    /**
     * The band's basic sleep from [startEpochSecond] to [endEpochSecond], oldest first: the light
     * and deep runs it measures whether or not TruSleep is on ("sleep without TruSleep"). Asked
     * as the minutes are: how many frames, then each.
     */
    public suspend fun sleepSpans(startEpochSecond: Long, endEpochSecond: Long): List<HuaweiSleepSpan> {
        val count = link.request(
            SERVICE,
            SLEEP_COUNT,
            huaweiTlv {
                empty(0x81)
                int(0x03, startEpochSecond.toInt())
                int(0x04, endEpochSecond.toInt())
            },
        ).tlv().child(0x81)?.int(0x02) ?: 0
        val spans = ArrayList<HuaweiSleepSpan>()
        for (index in 0 until count) {
            spans += sleepFrame(link.request(SERVICE, SLEEP_FRAME, huaweiTlv { child(0x81) { short(0x02, index) } }).tlv())
        }
        return spans.distinctBy { it.startEpochSecond }.sortedBy { it.startEpochSecond }
    }

    public companion object {
        public const val SERVICE: Int = 0x07
        public const val STEP_COUNT: Int = 0x0A
        public const val STEP_FRAME: Int = 0x0B
        public const val SLEEP_COUNT: Int = 0x0C
        public const val SLEEP_FRAME: Int = 0x0D

        /** The band's codes of a basic sleep run. */
        private const val BASIC_LIGHT = 0x06
        private const val BASIC_DEEP = 0x07

        /** A pause longer than this between runs starts another night. */
        private const val NIGHT_GAP_SECONDS = 2 * 60 * 60L

        /**
         * One sleep frame's runs: each a kind (light or deep; another is left out) and six bytes,
         * its start in seconds and its minutes, big-endian.
         */
        internal fun sleepFrame(answer: HuaweiTlv): List<HuaweiSleepSpan> =
            answer.child(0x81)?.children(0x83).orEmpty().mapNotNull { run ->
                val stage = when (run.byte(0x04)) {
                    BASIC_LIGHT -> HuaweiSleepStage.LIGHT
                    BASIC_DEEP -> HuaweiSleepStage.DEEP
                    else -> return@mapNotNull null
                }
                val time = run.bytes(0x05)?.takeIf { it.size == SLEEP_TIME_BYTES } ?: return@mapNotNull null
                val start = time.copyOfRange(0, 4).fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xFF) }
                val minutes = ((time[4].toInt() and 0xFF) shl 8) or (time[5].toInt() and 0xFF)
                HuaweiSleepSpan(start, minutes, stage).takeIf { minutes > 0 }
            }

        /**
         * [spans] as nights: runs closer than two hours to the one before are one night. A basic
         * night has its runs alone, none of the figures of a TruSleep night.
         */
        public fun basicNights(spans: List<HuaweiSleepSpan>): List<HuaweiSleepNight> {
            val nights = ArrayList<MutableList<HuaweiSleepSpan>>()
            for (span in spans.sortedBy { it.startEpochSecond }) {
                val night = nights.lastOrNull()
                val lastEnd = night?.last()?.let { it.startEpochSecond + it.minutes * MINUTE }
                if (night != null && lastEnd != null && span.startEpochSecond - lastEnd <= NIGHT_GAP_SECONDS) night += span else nights += mutableListOf(span)
            }
            return nights.map { runs ->
                val end = runs.last().let { it.startEpochSecond + it.minutes * MINUTE }
                HuaweiSleepNight(
                    recordStart = runs.first().startEpochSecond, recordEnd = end,
                    bedTime = null, fallAsleepTime = null, wakeupTime = null, risingTime = null, sleepScore = null,
                    sleepLatencyMinutes = null, sleepEfficiency = null, wakeCount = null, minHeartRate = null, maxHeartRate = null,
                    averageBreathRate = null, minOxygenSaturation = null, maxOxygenSaturation = null, disturbanceIndex = null,
                    spans = runs,
                )
            }
        }

        private const val SLEEP_TIME_BYTES = 6

        /** One frame's minutes: a base time, then each minute's offset from it and its fields. */
        internal fun frame(answer: HuaweiTlv): List<HuaweiActivityMinute> {
            val body = answer.child(0x81) ?: throw HuaweiProtocolException("a frame of minutes without its body")
            val base = body.long(0x03) ?: throw HuaweiProtocolException("a frame of minutes without its time")
            return body.children(0x84).mapNotNull { entry ->
                val offset = entry.byte(0x05) ?: return@mapNotNull null
                val data = entry.bytes(0x06) ?: return@mapNotNull null
                minute(base + MINUTE * offset, data)
            }
        }

        /**
         * One minute's fields. A first bitmap names them, its top bit saying a second follows. In
         * the first, from the lowest bit: an unknown pair of bytes, the steps, the calories and the
         * distance (two bytes each), another unknown pair, an unknown byte, the heart rate (one
         * byte). In the second each bit is one byte: the oxygen saturation, the resting heart rate,
         * then fields not known. A minute whose fields run past its bytes is dropped.
         */
        internal fun minute(startEpochSecond: Long, data: ByteArray): HuaweiActivityMinute? {
            if (data.isEmpty()) return null
            var at = 0
            val first = data[at++].toInt() and 0xFF
            val second = if (first and 0x80 != 0) {
                if (at >= data.size) return null
                data[at++].toInt() and 0xFF
            } else {
                0
            }
            val read = HashMap<Int, Int>()
            for (bit in 0 until 7) {
                if (first and (1 shl bit) == 0) continue
                val size = if (bit == 5 || bit == 6) 1 else 2
                if (at + size > data.size) return null
                read[bit] = if (size == 1) data[at].toInt() and 0xFF else ((data[at].toInt() and 0xFF) shl 8) or (data[at + 1].toInt() and 0xFF)
                at += size
            }
            for (bit in 0 until 8) {
                if (second and (1 shl bit) == 0) continue
                if (at >= data.size) return null
                read[SECOND + bit] = data[at++].toInt() and 0xFF
            }
            return HuaweiActivityMinute(
                startEpochSecond = startEpochSecond,
                steps = read[1],
                calories = read[2],
                distanceMeters = read[3],
                // 0 and 255 are what the band writes for no reading.
                heartRate = read[6]?.takeIf { it in 1..254 },
                oxygenSaturation = read[SECOND]?.takeIf { it in 1..100 },
                restingHeartRate = read[SECOND + 1]?.takeIf { it in 1..254 },
            )
        }

        private const val MINUTE = 60L
        private const val SECOND = 8
    }
}
