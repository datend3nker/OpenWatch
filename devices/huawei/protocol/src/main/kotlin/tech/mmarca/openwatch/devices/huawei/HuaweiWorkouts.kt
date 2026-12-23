package tech.mmarca.openwatch.devices.huawei

/** A workout the band lists, with how many of each of its parts it holds. */
public class HuaweiWorkoutIndex(
    public val number: Int,
    public val sampleBlocks: Int,
    public val paceBlocks: Int,
    /** Whether the band says it kept a route for it. */
    public val hasRoute: Boolean,
    /** How many messages of a swim's laps it kept ([HuaweiWorkouts.swimLaps]). */
    public val swimSegments: Int = 0,
)

/**
 * One length of a pool swim: its distance in metres, the stroke ([stroke]: 1 breaststroke,
 * 2 freestyle, 3 butterfly, 4 backstroke, 5 medley), the strokes
 * counted and its SWOLF where the band gave them, and its time in seconds.
 */
public class HuaweiSwimLap(
    public val distanceMeters: Int,
    public val stroke: Int,
    public val strokes: Int?,
    public val swolf: Int?,
    public val seconds: Int,
)

/** A workout's totals as the band summed them. A figure it did not give is null. */
public class HuaweiWorkoutTotals(
    public val number: Int,
    public val startEpochSecond: Long,
    public val endEpochSecond: Long,
    /** The band's code for the kind of workout. */
    public val type: Int?,
    public val kilocalories: Int?,
    public val distanceMeters: Int?,
    public val steps: Int?,
    /** Seconds of the workout not paused. */
    public val activeSeconds: Int?,
    public val elevationGainMeters: Double?,
    public val elevationLossMeters: Double?,
    /** The workout's VO2 max estimate, in ml/kg/min, worked out from the band's peak MET. */
    public val vo2Max: Double?,
    public val minHeartRate: Int?,
    public val maxHeartRate: Int?,
    public val aerobicEffect: Double?,
    public val anaerobicEffect: Double?,
    /** Minutes the band says recovery takes. */
    public val recoveryMinutes: Int?,
    public val trainingLoad: Int?,
)

/** One sample of a workout. A field the band did not fill is null. */
public class HuaweiWorkoutSample(
    public val epochSecond: Long,
    public val heartRate: Int? = null,
    public val metersPerSecond: Double? = null,
    /** Steps a minute, for a run or a walk. */
    public val stepRate: Int? = null,
    public val altitudeMeters: Double? = null,
    public val calories: Int? = null,
    /** Pedal revolutions a minute, for a ride. */
    public val rideCadence: Int? = null,
    public val watts: Int? = null,
    /** Strokes a minute, for a swim; the jumps a minute of a jump rope workout. */
    public val strokeRate: Int? = null,
    public val swolf: Int? = null,
)

/**
 * Service 0x17, the band's workouts: how many fall in a time range, then each one's totals and
 * its samples in blocks. A band that cannot list a range answers with an error, and the range is
 * asked again in halves, down to [MAX_HALVINGS]; one still refused there gives none.
 */
public class HuaweiWorkouts(private val link: HuaweiLink) {

    /** The workouts the band holds from [startEpochSecond] to [endEpochSecond], by number. */
    public suspend fun list(startEpochSecond: Long, endEpochSecond: Long, depth: Int = 0): List<HuaweiWorkoutIndex> {
        val answer = link.request(
            SERVICE,
            COUNT,
            huaweiTlv {
                child(0x81) {
                    int(0x03, startEpochSecond.toInt())
                    int(0x04, endEpochSecond.toInt())
                }
            },
        ).tlv()
        val body = answer.child(0x81)
        val count = body?.int(0x02) ?: 0
        val listed = body?.children(0x85).orEmpty().mapNotNull { entry ->
            val number = entry.int(0x06) ?: return@mapNotNull null
            val samples = entry.int(0x07) ?: 0
            if (number == 0 && samples == 0) return@mapNotNull null
            HuaweiWorkoutIndex(number, samples, entry.int(0x08) ?: 0, (entry.byte(0x0E) ?: 0) != 0, entry.int(0x09) ?: 0)
        }
        val failed = 0x7F in answer || (count != listed.size && count > 0)
        if (!failed) return listed.sortedBy { it.number }
        if (link.isRevoked) throw HuaweiRefusedException(HuaweiLink.REVOKED)
        // A band refuses to list a range it has no workouts in (within its session, unlike a
        // revoked one): halved as far as it goes, a range it still refuses holds none it will give.
        if (depth >= MAX_HALVINGS || endEpochSecond - startEpochSecond < MIN_SPLIT_SECONDS) return listed.sortedBy { it.number }
        val half = startEpochSecond + (endEpochSecond - startEpochSecond) / 2
        return (list(startEpochSecond, half, depth + 1) + list(half + 1, endEpochSecond, depth + 1)).distinctBy { it.number }.sortedBy { it.number }
    }

    /** Whether the band counts a walk's steps the newer way, which its samples then carry. */
    public suspend fun countsStepsNewWay(): Boolean =
        ((link.request(SERVICE, CAPABILITY, huaweiTlv { empty(0x01) }).tlv().int(0x01) ?: 0) and 0x02) != 0

    public suspend fun totals(number: Int): HuaweiWorkoutTotals? {
        val answer = link.request(SERVICE, TOTALS, huaweiTlv { child(0x81) { short(0x02, number) } }).tlv()
        if (0x7F in answer) return null
        val body = answer.child(0x81) ?: return null
        val peaks = body.bytes(0x0C)
        val maxMet = body.long(0x10)?.takeIf { it > 0 }
        return HuaweiWorkoutTotals(
            number = number,
            startEpochSecond = body.long(0x04) ?: return null,
            endEpochSecond = body.long(0x05) ?: return null,
            type = body.byte(0x14),
            kilocalories = body.int(0x06)?.takeIf { it >= 0 },
            distanceMeters = body.int(0x07)?.takeIf { it >= 0 },
            steps = body.int(0x08)?.takeIf { it >= 0 },
            activeSeconds = body.int(0x12)?.takeIf { it > 0 },
            elevationGainMeters = body.int(0x0B)?.takeIf { it >= 0 }?.let { it / DECI },
            elevationLossMeters = body.int(0x1B)?.takeIf { it >= 0 }?.let { it / DECI },
            vo2Max = maxMet?.let { it * MET_ML / MET_SCALE }?.takeIf { it in 10.0..100.0 },
            minHeartRate = peaks?.getOrNull(0)?.toInt()?.and(0xFF)?.takeIf { it in 1..254 },
            maxHeartRate = peaks?.getOrNull(1)?.toInt()?.and(0xFF)?.takeIf { it in 1..254 },
            aerobicEffect = body.int(0x0E)?.takeIf { it > 0 }?.let { it / DECI },
            anaerobicEffect = body.byte(0x20)?.takeIf { it in 1..254 }?.let { it / DECI },
            recoveryMinutes = body.int(0x11)?.takeIf { it > 0 },
            trainingLoad = body.int(0x0D)?.takeIf { it > 0 },
        )
    }

    /**
     * The laps in message [segment] of swim [number], in metres: the band gives each lap twice,
     * in metres and in yards (unit 1), and only the metric one is kept.
     * Empty for a message the band refuses.
     */
    public suspend fun swimLaps(number: Int, segment: Int): List<HuaweiSwimLap> {
        val answer = link.request(SERVICE, SWIM_LAPS, huaweiTlv { child(0x81) { short(0x02, number); short(0x08, segment) } }).tlv()
        if (0x7F in answer) return emptyList()
        return answer.child(0x81)?.children(0x83).orEmpty().mapNotNull { lap ->
            if ((lap.byte(0x05) ?: 0) != METRIC) return@mapNotNull null
            HuaweiSwimLap(
                distanceMeters = lap.int(0x04)?.takeIf { it > 0 } ?: return@mapNotNull null,
                stroke = lap.byte(0x0A) ?: FREESTYLE,
                strokes = lap.int(0x0B)?.takeIf { it >= 0 },
                swolf = lap.int(0x0C)?.takeIf { it > 0 },
                seconds = lap.int(0x0D)?.takeIf { it > 0 } ?: return@mapNotNull null,
            )
        }
    }

    /** The samples of block [index] of workout [number]; empty for a block the band refuses. */
    public suspend fun samples(number: Int, index: Int, newSteps: Boolean): List<HuaweiWorkoutSample> {
        val answer = link.request(
            SERVICE,
            SAMPLES,
            huaweiTlv {
                child(0x81) {
                    short(0x02, number)
                    short(0x03, index)
                    if (newSteps) byte(0x06, 1)
                    empty(0x07)
                }
            },
        ).tlv()
        if (0x7F in answer) return emptyList()
        val body = answer.child(0x81) ?: return emptyList()
        return block(body.bytes(0x04) ?: return emptyList(), body.bytes(0x05) ?: return emptyList(), body.int(0x09) ?: 0, body.int(0x08) ?: 0)
    }

    public companion object {
        public const val SERVICE: Int = 0x17
        public const val COUNT: Int = 0x07
        internal const val TOTALS = 0x08
        internal const val SAMPLES = 0x0A
        internal const val SWIM_LAPS = 0x0E
        private const val METRIC = 0
        private const val FREESTYLE = 2
        public const val CAPABILITY: Int = 0x15
        private const val MAX_HALVINGS = 5

        /** A range shorter than a day is not split: it cannot hold more workouts than the band lists at once. */
        private const val MIN_SPLIT_SECONDS = 86_400L
        private const val DECI = 10.0
        private const val MET_ML = 3.5
        private const val MET_SCALE = 65536.0

        /** The bytes of each field of a sample, by its bit; bit 6 is the inner block, of its own length. */
        private val FIELD_SIZES = intArrayOf(1, 2, 1, 2, 2, 4, -1, 2, 2, 2)

        /** The bytes of each field of the inner block, by its bit. */
        private val INNER_SIZES = intArrayOf(2, 2, 2, 1, 2, 1, 1, 1, 1, 2, 2, 1, 2, 2, 2, 2, 1, 1, 1, 2, 2, 1, 2)

        /**
         * One block's samples. Its 14-byte header: the workout's number and the block's (two
         * bytes each), the first sample's time (four), the seconds between samples (one), the
         * number of samples (two), each sample's size (one) and the bitmap of the fields a
         * sample has (two). The fields, in their bits' order: heart rate, speed (decimetres a
         * second), step rate, SWOLF, stroke rate, altitude (decimetres), the inner block (the
         * running form and the ride's cadence, its own bitmap), calories, frequency, power.
         */
        internal fun block(header: ByteArray, data: ByteArray, innerBitmap: Int, innerLength: Int): List<HuaweiWorkoutSample> {
            if (header.size != HEADER) throw HuaweiProtocolException("a workout block's header is not one")
            val start = int(header, 4).toLong() and 0xFFFFFFFFL
            val interval = header[8].toInt() and 0xFF
            val count = short(header, 9)
            val bitmap = short(header, 12)
            var size = 0
            for (bit in FIELD_SIZES.indices) if (bitmap and (1 shl bit) != 0) size += if (bit == 6) innerLength else FIELD_SIZES[bit]
            if (size == 0 || size * count != data.size) throw HuaweiProtocolException("a workout block's length does not match its fields")
            val innerOffsets = innerOffsets(innerBitmap)
            return (0 until count).map { index ->
                var at = index * size
                val fields = HashMap<Int, Int>()
                var inner: ByteArray? = null
                for (bit in FIELD_SIZES.indices) {
                    if (bitmap and (1 shl bit) == 0) continue
                    if (bit == 6) {
                        inner = data.copyOfRange(at, at + innerLength)
                        at += innerLength
                        continue
                    }
                    fields[bit] = read(data, at, FIELD_SIZES[bit])
                    at += FIELD_SIZES[bit]
                }
                val ride = inner?.let { bytes -> innerOffsets[INNER_RIDE_CADENCE]?.takeIf { it < bytes.size }?.let { bytes[it].toInt() and 0xFF } }
                val cadence = inner?.let { bytes -> innerOffsets[INNER_CADENCE]?.takeIf { it + 1 < bytes.size }?.let { short(bytes, it) } }
                HuaweiWorkoutSample(
                    epochSecond = start + interval.toLong() * index,
                    heartRate = fields[0]?.takeIf { it in 1..254 },
                    metersPerSecond = fields[1]?.takeIf { it in 0..0x7FFF }?.let { it / DECI },
                    stepRate = (fields[2]?.takeIf { it in 1..254 } ?: cadence?.takeIf { it in 1..400 }),
                    swolf = fields[3]?.takeIf { it in 1..0x7FFF },
                    strokeRate = fields[4]?.takeIf { it in 1..0x7FFF },
                    altitudeMeters = fields[5]?.takeIf { it != -1 && it != Int.MIN_VALUE }?.let { it / DECI },
                    calories = fields[7]?.takeIf { it in 0..0x7FFF },
                    rideCadence = ride?.takeIf { it in 1..254 },
                    watts = fields[9]?.takeIf { it in 1..0x7FFF },
                )
            }
        }

        private const val HEADER = 14
        private const val INNER_CADENCE = 0
        private const val INNER_RIDE_CADENCE = 11

        /** Where each field of the inner block starts, by its bit. */
        private fun innerOffsets(bitmap: Int): Map<Int, Int> {
            val offsets = HashMap<Int, Int>()
            var at = 0
            for (bit in INNER_SIZES.indices) {
                if (bitmap and (1 shl bit) == 0) continue
                offsets[bit] = at
                at += INNER_SIZES[bit]
            }
            return offsets
        }

        /** A field of one, two or four bytes; the four-byte one signed, as an altitude may be below the sea. */
        private fun read(bytes: ByteArray, at: Int, size: Int): Int = when (size) {
            1 -> bytes[at].toInt() and 0xFF
            2 -> short(bytes, at)
            else -> int(bytes, at)
        }

        private fun short(bytes: ByteArray, at: Int): Int = ((bytes[at].toInt() and 0xFF) shl 8) or (bytes[at + 1].toInt() and 0xFF)

        private fun int(bytes: ByteArray, at: Int): Int =
            ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
                ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
    }
}
