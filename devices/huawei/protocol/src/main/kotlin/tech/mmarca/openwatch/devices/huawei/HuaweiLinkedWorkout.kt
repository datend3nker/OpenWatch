package tech.mmarca.openwatch.devices.huawei

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Where a workout the phone runs stands in one second, as the band shows it; a figure not known is null. */
public class HuaweiLinkedFigures(
    public val phase: HuaweiLinkedPhase,
    public val elapsedSeconds: Long,
    public val distanceMetres: Double? = null,
    public val speedMetresPerSecond: Double? = null,
    public val averageSpeedMetresPerSecond: Double? = null,
    public val maxSpeedMetresPerSecond: Double? = null,
    public val activeKcal: Double? = null,
    public val totalKcal: Double? = null,
    public val ascentMetres: Double? = null,
    public val descentMetres: Double? = null,
    /** The band's own figures, sent back as the vendor's app does: its heart rate, steps and cadence. */
    public val heartRateBpm: Int? = null,
    public val steps: Long? = null,
    public val cadence: Int? = null,
)

public enum class HuaweiLinkedPhase(internal val code: Int) { RUNNING(1), PAUSED(2), STOPPED(3) }

/**
 * A workout the phone runs, shown on the band as Huawei Health shows it (captures of 2026-12-20):
 * the band is asked to take one ([PREPARE], [LINK] on), started ([CONTROL] with [START]), and
 * then sent the phone's figures once a second over DataSync, from [PHONE_APP] to [BAND_APP]
 * ([figures]); it answers each second with its own ([bandFigures]). A pause, a resume and the end
 * go as [CONTROL] again, with [LINK] off. The band keeps the workout as one of its own too.
 *
 * Only what the captures showed is sent: the vendor's app's field ids, sizes and order, and the
 * empty slots between them, with the unknown fields as zero. The resume ([RESUME]) and the codes
 * of a walk and a ride (2 and 3; 130 and 131 on the screen) follow the run's (1 and 129) without
 * a capture of their own.
 */
public object HuaweiLinkedWorkout {
    public const val WORKOUT: Int = 0x17
    public const val STATUS: Int = 0x03
    public const val CONTROL: Int = 0x01
    public const val LINK: Int = 0x12
    public const val PREPARE: Int = 0x15

    public const val START: Int = 1
    public const val PAUSE: Int = 2
    public const val RESUME: Int = 3
    public const val STOP: Int = 4

    public const val PHONE_APP: String = "hw.sport.linkage.app"
    public const val BAND_APP: String = "hw.sport.linkage.device"
    public const val POSTURE_PHONE_APP: String = "hw.linkage.watch.posture.app"
    public const val POSTURE_BAND_APP: String = "hw.linkage.watch.posture.device"

    /** DataSync's data command, which carries the figures both ways. */
    public const val DATA: Int = 0x03
    private const val FIGURES_CONFIG = 0x0000C354
    private const val POSTURE_CONFIG = 0x000493E1
    private const val POSTURE_FIELD = 0x11E1A926

    /** The band's own code for a heart rate it has none of. */
    private const val NO_HEART_RATE = 0xFF

    /** The run, the walk and the ride as the band's workouts number them; on its screen they are 128 more. */
    private const val SCREEN_OFFSET = 128

    /** Whether a band with [capabilities] shows a workout the phone runs. */
    public fun available(capabilities: HuaweiCapabilities): Boolean =
        capabilities.supports(WORKOUT, CONTROL) && capabilities.supports(WORKOUT, LINK) && capabilities.expands(HuaweiDataSync.CONFIG_BIT)

    /** Whether a workout runs on the band: the vendor's app asks it first. */
    public fun status(): HuaweiTlv = huaweiTlv { child(0x81) {} }

    public fun prepare(): HuaweiTlv = huaweiTlv { empty(0x01) }

    /** The band follows the phone's workout ([on]), or no longer. */
    public fun link(on: Boolean): HuaweiTlv = huaweiTlv { byte(0x01, if (on) 1 else 0) }

    /** [operation] ([START], [PAUSE], [RESUME], [STOP]) of a workout of [sport] that began at [startEpochSecond], said at [nowEpochSecond]. */
    public fun control(operation: Int, sport: Int, nowEpochSecond: Long, startEpochSecond: Long): HuaweiTlv = huaweiTlv {
        child(0x81) {
            byte(0x02, operation)
            byte(0x03, sport)
            byte(0x05, 1)
            int(0x06, nowEpochSecond.toInt())
            child(0x87) {
                int(0x08, 0)
                int(0x09, 0)
                int(0x0A, 0)
            }
            byte(0x0B, 1)
            int(0x0C, startEpochSecond.toInt())
            byte(0x0D, 0)
            byte(0x0E, 0)
        }
    }

    /**
     * The band's workout code for a Health Connect exercise type: a run, a walk or a ride; null
     * for another, which the band is not asked to show.
     */
    public fun sport(exerciseType: Int): Int? = when (exerciseType) {
        RUNNING -> 1
        WALKING -> 2
        BIKING -> 3
        else -> null
    }

    /**
     * One second's figures, as the vendor's app sends them: distance and ascent in decimetres,
     * energy in calories (a thousandth of a kcal), speeds in hundredths of a km/h, the pace in
     * seconds a km, the time in seconds; at [atEpochSecond].
     */
    public fun figures(figures: HuaweiLinkedFigures, sport: Int, atEpochSecond: Long): HuaweiTlv {
        val pace = figures.speedMetresPerSecond?.takeIf { it > MIN_SPEED }?.let { (METRES_A_KM / it).roundToInt() }?.coerceAtMost(MAX_SHORT) ?: 0
        val fields = listOf(
            Field(0x02FB013E, 4, 0),
            Field(0x02FB031D, 4, decimetres(figures.distanceMetres)),
            Field(0x02FB0366, 1, figures.heartRateBpm?.takeIf { it in 1 until NO_HEART_RATE }?.toLong() ?: NO_HEART_RATE.toLong()),
            Field(0x02FB033F, 2, 0),
            Field(0x02FB0322, 1, figures.phase.code.toLong()),
            Field(0x02FB0289, 4, calories(figures.activeKcal)),
            Field(0x02FB0391, 1, 0),
            EMPTY,
            Field(0x02FB0257, 2, 0),
            Field(0x02FB01AB, 4, decimetres(figures.ascentMetres)),
            EMPTY,
            Field(0x02FB035A, 2, 0),
            Field(0x02FB037A, 2, hundredthsKmh(figures.averageSpeedMetresPerSecond)),
            Field(0x02FB024F, 2, 0),
            Field(0x02FB03F3, 2, pace.toLong()),
            Field(0x02FB0076, 2, 0),
            Field(0x02FB00CC, 1, 0),
            Field(0x02FB03C6, 2, 0),
            Field(0x02FB0263, 2, hundredthsKmh(figures.maxSpeedMetresPerSecond)),
            EMPTY,
            EMPTY,
            Field(0x02FB002B, 1, (sport + SCREEN_OFFSET).toLong()),
            Field(0x02FB035D, 4, calories(figures.totalKcal)),
            Field(0x02FB02F1, 2, (figures.cadence ?: 0).toLong()),
            Field(0x02FB0315, 2, 0),
            Field(0x02FB01AC, 4, figures.elapsedSeconds),
            Field(0x02FB02CC, 4, figures.steps ?: 0),
            Field(0x02FB030D, 2, 0),
            Field(0x02FB0326, 4, decimetres(figures.descentMetres)),
        )
        return data(PHONE_APP, BAND_APP, FIGURES_CONFIG, atEpochSecond.toInt()) {
            for (field in fields) {
                child(0x87) {
                    int(0x08, field.id)
                    if (field.size > 0) bytes(0x09, field.encode())
                }
            }
        }
    }

    /** What the vendor's app sends beside the figures each second: the phone's posture, always 0, at [atMillis] of its own clock. */
    public fun posture(atMillis: Long): HuaweiTlv = data(POSTURE_PHONE_APP, POSTURE_BAND_APP, POSTURE_CONFIG, atMillis.toInt()) {
        child(0x87) {
            int(0x08, POSTURE_FIELD)
            byte(0x09, 0)
        }
    }

    /** The band's own figures of one second, by field id; null for a message that is not them. */
    public fun bandFigures(body: HuaweiTlv): Map<Int, Long>? {
        if (body.string(0x01) != BAND_APP) return null
        return body.child(0x86)?.children(0x87).orEmpty().mapNotNull { field ->
            val id = field.bytes(0x08)?.takeIf { it.size == Int.SIZE_BYTES }?.let { unsigned(it).toInt() } ?: return@mapNotNull null
            val value = field.bytes(0x09)?.takeIf { it.isNotEmpty() && it.size <= Long.SIZE_BYTES }?.let(::unsigned) ?: return@mapNotNull null
            id to value
        }.toMap()
    }

    /** The band's heart rate, steps and cadence among [figures] (from [bandFigures]); a heart rate of none is null. */
    public fun bandHeartRate(figures: Map<Int, Long>): Int? = figures[0x02FB0366]?.toInt()?.takeIf { it in 1 until NO_HEART_RATE }
    public fun bandSteps(figures: Map<Int, Long>): Long? = figures[0x02FB02CC]
    public fun bandCadence(figures: Map<Int, Long>): Int? = figures[0x02FB02F1]?.toInt()

    /** [bytes] as one big-endian number, unsigned. */
    private fun unsigned(bytes: ByteArray): Long = bytes.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xFF) }

    private fun data(source: String, destination: String, config: Int, at: Int, fields: HuaweiTlvBuilder.() -> Unit): HuaweiTlv = huaweiTlv {
        string(0x01, source)
        string(0x02, destination)
        int(0x03, config)
        int(0x04, at)
        int(0x05, at)
        child(0x86, fields)
    }

    private class Field(val id: Int, val size: Int, value: Long) {
        private val bounded = value.coerceIn(0, (1L shl (8 * size.coerceAtMost(4))) - 1)

        fun encode(): ByteArray = ByteArray(size) { index -> (bounded ushr (8 * (size - 1 - index))).toByte() }
    }

    private val EMPTY = Field(-1, 0, 0)

    private fun decimetres(metres: Double?): Long = metres?.let { (it * DECIMETRES_A_METRE).roundToLong() } ?: 0
    private fun calories(kcal: Double?): Long = kcal?.let { (it * CALORIES_A_KCAL).roundToLong() } ?: 0
    private fun hundredthsKmh(metresPerSecond: Double?): Long = metresPerSecond?.let { (it * HUNDREDTHS_KMH_A_MPS).roundToLong() } ?: 0

    private const val DECIMETRES_A_METRE = 10.0
    private const val CALORIES_A_KCAL = 1000.0
    private const val HUNDREDTHS_KMH_A_MPS = 360.0
    private const val METRES_A_KM = 1000.0
    private const val MIN_SPEED = 0.1
    private const val MAX_SHORT = 0xFFFF

    // Health Connect's exercise types, as ExerciseSessionRecord numbers them.
    private const val BIKING = 8
    private const val RUNNING = 56
    private const val WALKING = 79
}
