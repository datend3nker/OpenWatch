package tech.mmarca.openwatch.wearlink

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs
import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.signal.EcgHeartRate

/**
 * One ECG the watch recorded: when its first sample was taken, at what rate, how many samples
 * it holds, and what [EcgHeartRate] read from it. Its trace comes as [WearLinkEcgChunk]s of the
 * same [epochMillis]. A field the watch could not tell is null.
 */
data class WearLinkEcgRecording(
    val epochMillis: Long,
    val sampleRateHz: Int,
    val sampleCount: Int,
    val bpm: Int?,
    val rhythm: EcgHeartRate.Rhythm?,
    /** [EcgHeartRate.Result.irregularity] in thousandths. */
    val irregularity1000: Int?,
    val pWave: Boolean?,
)

/**
 * [WearLinkEcg.CHUNK_SAMPLES] samples of an ECG's trace, at most, in microvolts, from [epochMillis]
 * on; [recordingMillis] is its recording's [WearLinkEcgRecording.epochMillis]. A sample the watch
 * did not get is null.
 */
data class WearLinkEcgChunk(
    val epochMillis: Long,
    val recordingMillis: Long,
    val sampleRateHz: Int,
    val microvolts: List<Int?>,
)

/**
 * The ECG's two lines: the recording, served to `SINCE ec`, and its trace, served to `SINCE et`
 * in chunks a line each.
 *
 * - `EC <startMillis> <sampleRateHz> <sampleCount> <bpm|-> <rhythm|-> <irregularity1000|-> <pWave 1|0|->`
 * - `ET <chunkMillis> <startMillis> <sampleRateHz> <base64>`: the samples as signed 16-bit little-endian
 *   microvolts, [NO_SAMPLE] for one the watch did not get, at most [CHUNK_SAMPLES] of them, so the line
 *   stays under [WearLinkProtocol.MAX_LINE_LENGTH].
 *
 * The watch writes a recording's chunks before the recording itself, so a phone that has the `EC` line
 * has its chunks once both series are read to the same point. A reader takes the fields it knows and
 * ignores any after them, so either line may grow at its end.
 */
object WearLinkEcg {

    const val RECORDING_WORD: String = "EC"
    const val CHUNK_WORD: String = "ET"

    /** A quarter of a second at the platform's 500 Hz: 336 characters of base64. */
    const val CHUNK_SAMPLES: Int = 125

    /** The 16-bit value for a sample the watch did not get. */
    const val NO_SAMPLE: Short = Short.MIN_VALUE

    private const val NO_VALUE = "-"
    private const val RECORDING_FIELDS = 8
    private const val CHUNK_FIELDS = 5
    private const val MAX_RATE_HZ = 2_000
    private const val MAX_SAMPLES = 10 * 60 * MAX_RATE_HZ
    private const val MAX_BPM = 300
    private const val MICROVOLTS_PER_MILLIVOLT = 1_000f
    private const val BYTES_PER_SAMPLE = 2

    /**
     * The recording and its chunks for [millivolts] sampled at [sampleRateHz], the first at
     * [startMillis], with what [result] read from them (null when it read nothing). The watch's
     * samples carry an offset of their own (the Samsung platform's sit near 190 with a swing of
     * about 12, which no millivolt scale fits, so the trace clipped flat at the 16-bit limit):
     * the trace is kept without it and scaled so the recording's [PEAK_PERCENTILE] peak is [PEAK_MILLIVOLTS]
     * millivolts, half a row of the phone's paper, so its shape is the recording's and its height is relative, not calibrated.
     * A sample past the 16-bit range is clipped to it.
     */
    fun of(startMillis: Long, sampleRateHz: Int, rawMillivolts: FloatArray, result: EcgHeartRate.Result?): Pair<WearLinkEcgRecording, List<WearLinkEcgChunk>> {
        val millivolts = normalised(rawMillivolts)
        val recording = WearLinkEcgRecording(
            epochMillis = startMillis,
            sampleRateHz = sampleRateHz,
            sampleCount = millivolts.size,
            bpm = result?.bpm,
            rhythm = result?.rhythm,
            irregularity1000 = result?.irregularity?.let { (it * 1000).roundToInt() },
            pWave = result?.pWave,
        )
        val chunks = (millivolts.indices step CHUNK_SAMPLES).map { from ->
            val to = minOf(from + CHUNK_SAMPLES, millivolts.size)
            WearLinkEcgChunk(
                epochMillis = startMillis + from * 1000L / sampleRateHz,
                recordingMillis = startMillis,
                sampleRateHz = sampleRateHz,
                microvolts = (from until to).map { i -> millivolts[i].takeUnless { it.isNaN() }?.let(::microvolts) },
            )
        }
        return recording to chunks
    }

    /** [samples] less their median, scaled so the [PEAK_PERCENTILE] of their size is [PEAK_MILLIVOLTS]; NaN stays NaN. */
    private fun normalised(samples: FloatArray): FloatArray {
        val known = samples.filter { !it.isNaN() }.sorted()
        if (known.isEmpty()) return samples
        val offset = known[known.size / 2]
        val sizes = known.map { abs(it - offset) }.sorted()
        val peak = sizes[((sizes.size - 1) * PEAK_PERCENTILE).toInt()]
        // A flat recording has no shape to scale.
        val gain = if (peak > 0f) PEAK_MILLIVOLTS / peak else 1f
        return FloatArray(samples.size) { (samples[it] - offset) * gain }
    }

    /**
     * [millivolts] for showing: the slow drift of the electrodes' contact taken off (each sample less
     * the mean of the [BASELINE_SECONDS] around it) and the gain set so a typical beat, the median of
     * each second's largest swing, is [BEAT_MILLIVOLTS] tall. The stored trace is scaled by its
     * 99.9th percentile, which a drift or a start-up swing sets, and the beats then draw tiny. NaN stays NaN.
     */
    fun flattened(millivolts: FloatArray, sampleRateHz: Int): FloatArray {
        val n = millivolts.size
        if (n == 0 || sampleRateHz <= 0) return millivolts
        val sums = DoubleArray(n + 1)
        val counts = IntArray(n + 1)
        for (i in 0 until n) {
            val known = !millivolts[i].isNaN()
            sums[i + 1] = sums[i] + if (known) millivolts[i] else 0f
            counts[i + 1] = counts[i] + if (known) 1 else 0
        }
        val half = maxOf(1, (BASELINE_SECONDS * sampleRateHz / 2).toInt())
        val flat = FloatArray(n) { i ->
            if (millivolts[i].isNaN()) return@FloatArray Float.NaN
            val from = maxOf(0, i - half)
            val to = minOf(n, i + half + 1)
            millivolts[i] - (sums[to] - sums[from]).toFloat() / (counts[to] - counts[from])
        }
        val swings = (0 until n step sampleRateHz).mapNotNull { from ->
            (from until minOf(from + sampleRateHz, n)).maxOfOrNull { i -> if (flat[i].isNaN()) 0f else abs(flat[i]) }
        }.sorted()
        val beat = swings.getOrNull(swings.size / 2) ?: 0f
        if (beat <= 0f) return flat
        val gain = BEAT_MILLIVOLTS / beat
        return FloatArray(n) { flat[it] * gain }
    }

    private const val BASELINE_SECONDS = 0.8f
    private const val BEAT_MILLIVOLTS = 1.2f

    private const val PEAK_PERCENTILE = 0.999f
    private const val PEAK_MILLIVOLTS = 1.5f

    private fun microvolts(millivolts: Float): Int =
        (millivolts * MICROVOLTS_PER_MILLIVOLT).roundToInt().coerceIn(NO_SAMPLE + 1, Short.MAX_VALUE.toInt())

    fun format(recording: WearLinkEcgRecording): String = with(recording) {
        "$RECORDING_WORD $epochMillis $sampleRateHz $sampleCount ${bpm.or()} ${rhythm?.name ?: NO_VALUE} " +
            "${irregularity1000.or()} ${pWave?.let { if (it) "1" else "0" } ?: NO_VALUE}"
    }

    /** Null unless [line] is a well-formed `EC` line; a rhythm this build does not know is left unknown. */
    fun parseRecording(line: String): WearLinkEcgRecording? {
        val f = line.trim().split(' ').filter { it.isNotEmpty() }
        if (f.size < RECORDING_FIELDS || f[0] != RECORDING_WORD) return null
        val at = f[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val rate = f[2].toIntOrNull()?.takeIf { it in 1..MAX_RATE_HZ } ?: return null
        val count = f[3].toIntOrNull()?.takeIf { it in 0..MAX_SAMPLES } ?: return null
        return WearLinkEcgRecording(
            epochMillis = at,
            sampleRateHz = rate,
            sampleCount = count,
            bpm = f[4].toIntOrNull()?.takeIf { it in 1..MAX_BPM },
            rhythm = EcgHeartRate.Rhythm.entries.firstOrNull { it.name == f[5] },
            irregularity1000 = f[6].toIntOrNull()?.takeIf { it >= 0 },
            pWave = when (f[7]) {
                "1" -> true
                "0" -> false
                else -> null
            },
        )
    }

    fun format(chunk: WearLinkEcgChunk): String = with(chunk) {
        val bytes = ByteBuffer.allocate(microvolts.size * BYTES_PER_SAMPLE).order(ByteOrder.LITTLE_ENDIAN)
        for (v in microvolts) bytes.putShort(v?.toShort() ?: NO_SAMPLE)
        "$CHUNK_WORD $epochMillis $recordingMillis $sampleRateHz ${Base64.getEncoder().encodeToString(bytes.array())}"
    }

    /** Null unless [line] is a well-formed `ET` line of at most [CHUNK_SAMPLES] samples. */
    fun parseChunk(line: String): WearLinkEcgChunk? {
        val f = line.trim().split(' ').filter { it.isNotEmpty() }
        if (f.size < CHUNK_FIELDS || f[0] != CHUNK_WORD) return null
        val at = f[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val recording = f[2].toLongOrNull()?.takeIf { it in 1..at } ?: return null
        val rate = f[3].toIntOrNull()?.takeIf { it in 1..MAX_RATE_HZ } ?: return null
        val raw = runCatching { Base64.getDecoder().decode(f[4]) }.getOrNull() ?: return null
        if (raw.size % BYTES_PER_SAMPLE != 0 || raw.size / BYTES_PER_SAMPLE > CHUNK_SAMPLES) return null
        val shorts = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return WearLinkEcgChunk(at, recording, rate, List(shorts.remaining()) { i -> shorts.get(i).takeIf { it != NO_SAMPLE }?.toInt() })
    }

    private fun Int?.or(): String = this?.toString() ?: NO_VALUE
}
