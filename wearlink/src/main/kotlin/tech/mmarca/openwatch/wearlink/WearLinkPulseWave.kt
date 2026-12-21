package tech.mmarca.openwatch.wearlink

/**
 * The pulse-wave features of one short PPG window of a wrist at rest, worked out on the watch
 * (health-calculations' `PulseWaveFeatures`), in the link's whole units: tenths of a millisecond,
 * hundredths of a percent, thousandths. They describe the shape of the waveform; nothing here is a
 * blood pressure or a claim about one. A window the library found to be no pulse signal at all is never sent;
 * one it found weak is, with its [quality100] below 50, so the phone can show it and leave it out of a comparison.
 *
 * @property epochMillis the start of the 30 s window.
 * @property beats the beats the medians rest on; [detectedBeats] the ones the detector found.
 * @property quality100 the window's confidence in whole percent, 0..100 (`PulseWaveWindow.confidencePercent`): good from 50,
 *   high from 75; a ranking, not a calibrated probability. Older watches sent only windows from 50 up under the same field.
 * @property intervalMillis the median peak-to-peak interval.
 * @property rise10 the median rise time, foot to systolic peak, in tenths of a millisecond. The watch
 *   samples at 25 Hz, so one sample is 400 of these tenths: the median interpolates, it does not resolve.
 * @property widthHalf10 the median pulse width at half height, tenths of a millisecond.
 * @property bOverA1000 the second derivative's b over a, thousandths (negative).
 * @property augmentation1000 (b - c) over a, thousandths: a proxy at 25 Hz, not an augmentation index.
 * @property motion1000 the median spread of the accelerometer's magnitude over the window, in
 *   thousandths of a m/s², null when the watch had no reading.
 * @property onDemand the wearer asked for it ("measure now": 60 s, sitting still, for a comparison with a cuff)
 *   instead of the daytime log taking it (30 s).
 */
data class WearLinkPulseWave(
    val epochMillis: Long,
    val beats: Int,
    val detectedBeats: Int,
    val quality100: Int,
    val intervalMillis: Int,
    val rise10: Int,
    val widthHalf10: Int?,
    val bOverA1000: Int?,
    val augmentation1000: Int?,
    val motion1000: Int?,
    val onDemand: Boolean = false,
)

/**
 * The `PW` line, one a window, served to `SINCE pw`:
 *
 * `PW <startMillis> <beats> <detected> <quality100> <intervalMs> <rise10> <width10|-> <bOverA1000|-> <aug1000|-> <motion1000|-> [D]`
 *
 * The last field, `D`, marks a window the wearer asked for ([WearLinkPulseWave.onDemand]); a line without it is
 * a daytime window, which is every line an older watch sent. A phone that predates it reads the line without it.
 *
 * A reader takes the fields it knows and ignores any after them, so the line may grow at its end. A
 * phone that does not know the series never asks for it, and one that reads a line it cannot parse drops it.
 */
object WearLinkPulseWaves {

    const val WORD: String = "PW"

    private const val NO_VALUE = "-"
    private const val FIELDS = 11
    private const val ON_DEMAND = "D"
    private const val MAX_BEATS = 200
    private const val MAX_INTERVAL_MILLIS = 2_000
    private const val MAX_MILLIS10 = 20_000
    private const val MAX_RATIO1000 = 20_000

    fun format(window: WearLinkPulseWave): String = with(window) {
        "$WORD $epochMillis $beats $detectedBeats $quality100 $intervalMillis $rise10 ${widthHalf10.or()} " +
            "${bOverA1000.or()} ${augmentation1000.or()} ${motion1000.or()}" + if (onDemand) " $ON_DEMAND" else ""
    }

    /** Null unless [line] is a well-formed `PW` line; a feature out of its range is left unknown, the window's other figures hold. */
    fun parse(line: String): WearLinkPulseWave? {
        val f = line.trim().split(' ').filter { it.isNotEmpty() }
        if (f.size < FIELDS || f[0] != WORD) return null
        val beats = f[2].toIntOrNull()?.takeIf { it in 1..MAX_BEATS } ?: return null
        val detected = f[3].toIntOrNull()?.takeIf { it in beats..MAX_BEATS + 1 } ?: return null
        if (!(7..10).all { isWellFormed(f[it]) }) return null
        return WearLinkPulseWave(
            epochMillis = f[1].toLongOrNull()?.takeIf { it > 0 } ?: return null,
            beats = beats,
            detectedBeats = detected,
            quality100 = f[4].toIntOrNull()?.takeIf { it in 0..100 } ?: return null,
            intervalMillis = f[5].toIntOrNull()?.takeIf { it in 1..MAX_INTERVAL_MILLIS } ?: return null,
            rise10 = f[6].toIntOrNull()?.takeIf { it in 1..MAX_MILLIS10 } ?: return null,
            widthHalf10 = value(f[7], 1..MAX_MILLIS10),
            bOverA1000 = value(f[8], -MAX_RATIO1000..0),
            augmentation1000 = value(f[9], -MAX_RATIO1000..MAX_RATIO1000),
            motion1000 = value(f[10], 0..Int.MAX_VALUE),
            onDemand = f.getOrNull(FIELDS) == ON_DEMAND,
        )
    }

    /** An optional field is "-" or a number; anything else breaks the line. */
    private fun isWellFormed(field: String): Boolean = field == NO_VALUE || field.toIntOrNull() != null

    private fun value(field: String, range: IntRange): Int? = field.toIntOrNull()?.takeIf { it in range }

    private fun Int?.or(): String = this?.toString() ?: NO_VALUE
}
