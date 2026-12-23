package tech.mmarca.openwatch.devices.huawei

/**
 * What a band's own stress measuring starts from: a stress score (1 to 99), the twelve figures
 * of the heart's rhythm it was worked out from, and when it was taken, in seconds since 1970.
 * A band measures no stress until the phone has sent it one.
 */
public class HuaweiStressCalibration(public val score: Int, public val features: List<Float>, public val endEpochSecond: Long) {
    init {
        require(features.size == FEATURES) { "a calibration has $FEATURES figures" }
    }

    /** One line, as the store keeps it; each figure as its bits, so none is rounded. */
    public fun encode(): String = "$score|$endEpochSecond|" + features.joinToString(",") { it.toRawBits().toString() }

    public companion object {
        public const val FEATURES: Int = 12

        /** What [encode] wrote, or null for text that is not that. */
        public fun decode(text: String?): HuaweiStressCalibration? {
            val parts = text?.split('|') ?: return null
            if (parts.size != 3) return null
            val score = parts[0].toIntOrNull()?.takeIf { it in SCORES } ?: return null
            val end = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
            val features = parts[2].split(',').map { it.toIntOrNull()?.let(Float::fromBits) ?: return null }
            return if (features.size == FEATURES) HuaweiStressCalibration(score, features, end) else null
        }

        internal val SCORES = 1..99
    }
}

/** One heartbeat of the band's rhythm test: the time since the beat before it, in milliseconds, and how good the signal was (100 is good). */
public class HuaweiBeat(public val intervalMillis: Int, public val quality: Int)

/**
 * A band's own stress measuring (service 0x20) and the rhythm test that calibrates it (service
 * 0x19). The band measures stress through the day only once the phone has sent it a first
 * score with the figures behind it, as the vendor's app does after its one-minute test: the
 * phone starts the band's rhythm test, the band sends each heartbeat for a minute, and the
 * phone works the figures and the score out ([calibration]). Until then the band's stress app
 * asks for the vendor's app.
 */
public object HuaweiStress {
    public const val SERVICE: Int = 0x20
    public const val AUTOMATIC: Int = 0x09

    public const val RHYTHM_SERVICE: Int = 0x19
    public const val RHYTHM_SWITCH: Int = 0x01
    public const val RHYTHM_BEATS: Int = 0x05

    /** The newer abilities' bit of a band that reads the wearer's mood, which it switches with its stress. */
    public const val EMOTION_BIT: Int = 206
    private const val EMOTION_CONFIG_ID = 900_500_028
    private const val EMOTION_PHONE_APP = "hw.health.emotion"
    private const val EMOTION_BAND_APP = "hw.watch.health.emotion"

    private const val ON = 1
    private const val OFF = 2
    private const val TEST_START = 3
    private const val TEST_STOP = 4

    /**
     * Whether the band measures stress on its own, once calibrated. Its rhythm test is not asked
     * about apart: a band that has the one has the other.
     */
    public fun available(capabilities: HuaweiCapabilities): Boolean = capabilities.supports(SERVICE, AUTOMATIC)

    /** Whether the band's mood reading is switched with its stress, over DataSync. */
    public fun switchesEmotions(capabilities: HuaweiCapabilities): Boolean =
        capabilities.expands(EMOTION_BIT) && capabilities.expands(HuaweiDataSync.CONFIG_BIT)

    /** Stress measuring on, from [calibration]. */
    public fun on(calibration: HuaweiStressCalibration): HuaweiSetting = HuaweiSetting(SERVICE, AUTOMATIC, huaweiTlv {
        byte(0x01, ON)
        byte(0x02, calibration.score)
        bytes(0x03, ByteArray(calibration.features.size * Float.SIZE_BYTES).also { bytes ->
            calibration.features.forEachIndexed { index, figure ->
                val bits = figure.toRawBits()
                for (byte in 0 until Float.SIZE_BYTES) bytes[index * Float.SIZE_BYTES + byte] = (bits ushr (8 * (Float.SIZE_BYTES - 1 - byte))).toByte()
            }
        })
        int(0x04, calibration.endEpochSecond.toInt())
    })

    /**
     * Stress measuring on with the switch alone, as Huawei Health sends it at each connection (a
     * capture of 2026-12-20): a band that works its stress out without a first measurement from the
     * phone takes it, an older one refuses it and wants [on] with a calibration.
     */
    public fun switchOn(): HuaweiSetting = HuaweiSetting(SERVICE, AUTOMATIC, huaweiTlv { byte(0x01, ON) })

    /** Stress measuring off. */
    public fun off(): HuaweiSetting = HuaweiSetting(SERVICE, AUTOMATIC, huaweiTlv { byte(0x01, OFF) })

    /** The band's mood reading on or off: a DataSync config message, sent unawaited. */
    public fun emotions(on: Boolean): HuaweiTlv = HuaweiDataSync.config(
        EMOTION_PHONE_APP,
        EMOTION_BAND_APP,
        listOf(HuaweiDataSyncConfig(EMOTION_CONFIG_ID, action = 1, data = huaweiTlv { byte(0x01, if (on) 1 else 0) }.encode())),
    )

    /** Starts the band's rhythm test, or stops it. While it runs the band sends its beats unasked ([beats]). */
    public fun rhythmTest(start: Boolean): HuaweiTlv = huaweiTlv { byte(0x01, if (start) TEST_START else TEST_STOP) }

    /** The beats one message of the rhythm test carries; one with no signal at all is left out. */
    public fun beats(body: HuaweiTlv): List<HuaweiBeat> =
        body.child(0x82)?.children(0x83).orEmpty().mapNotNull { beat ->
            val interval = beat.int(0x04) ?: return@mapNotNull null
            val quality = beat.byte(0x05) ?: return@mapNotNull null
            if (quality == 0) null else HuaweiBeat(interval, quality)
        }

    /**
     * The calibration [beats], taken over [seconds] and ending at [endEpochSecond], give: null
     * where they are too few or too unsteady for the figures ([HuaweiStressHrv.features]), which
     * is so when the band sat loose or the wearer moved.
     */
    public fun calibration(beats: List<HuaweiBeat>, seconds: Int, endEpochSecond: Long): HuaweiStressCalibration? {
        val figures = HuaweiStressHrv.features(beats.map { it.intervalMillis }, beats.map { it.quality }, seconds) ?: return null
        val score = HuaweiStressScore.score(HuaweiStressScore.factor(figures))
        // The band's record has twelve figures; the last two are not worked out, and go as zero.
        return HuaweiStressCalibration(score, figures.toList() + List(HuaweiStressCalibration.FEATURES - figures.size) { 0f }, endEpochSecond)
    }
}
