package tech.mmarca.openwatch.devices.huawei

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** One ECG the band recorded: its span, the heart rate it gave it, and its trace as the band keeps it. */
public class HuaweiEcgReading(
    public val startEpochSecond: Long,
    public val endEpochSecond: Long,
    /** The band's own average; 0 where it gave none. */
    public val averageHeartRate: Int,
    /** The band's values, in millionths of a millivolt. */
    public val samples: FloatArray,
) {
    /** The samples a second: the trace over its span; 0 for a span of none. */
    public val sampleRateHz: Int
        get() = (endEpochSecond - startEpochSecond).takeIf { it > 0 }?.let { (samples.size.toDouble() / it).roundToInt() } ?: 0

    /** The trace in millivolts. */
    public fun millivolts(): FloatArray = FloatArray(samples.size) { samples[it] / UNITS_PER_MILLIVOLT }

    private companion object {
        const val UNITS_PER_MILLIVOLT = 1_000_000f
    }
}

/**
 * The band's ECG file (newer file service, kind [HuaweiFileType.ECG]), on a band with newer ability
 * [BIT]. Big-endian: a 32-byte header with the format's version and the length of the app's package
 * name, which follows; then, in version 0, each recording: its start and end (epoch seconds), the
 * trace's length in bytes, the band app's version (32 bytes), the band's finding, its average heart
 * rate, two bytes unread, the wearer's symptoms, and the trace as 32-bit floats.
 */
public object HuaweiEcgFile {
    public const val FILE_NAME: String = "ecg_analysis_data.bin"
    public const val BIT: Int = 106

    private const val HEADER = 32
    private const val RECORDING_HEADER = 56
    private const val APP_VERSION = 32

    /** A trace longer than any a band records (ten minutes at 1 kHz) is taken as a misread. */
    private const val MAX_TRACE = 2_400_000

    public fun available(capabilities: HuaweiCapabilities): Boolean = capabilities.expands(BIT)

    /**
     * The recordings in [file]; none for a file too short or of another version. A recording whose
     * times do not read (before 1970, after [nowEpochSecond], or ending before it starts) ends the
     * reading, and those before it are kept.
     */
    public fun parse(file: ByteArray, nowEpochSecond: Long): List<HuaweiEcgReading> {
        if (file.size < HEADER) return emptyList()
        val buffer = ByteBuffer.wrap(file).order(ByteOrder.BIG_ENDIAN)
        buffer.position(6)
        val version = buffer.short.toInt() and 0xFFFF
        val packageLength = buffer.get().toInt() and 0xFF
        if (version != 0 || HEADER + packageLength > file.size) return emptyList()
        buffer.position(HEADER + packageLength)
        val readings = ArrayList<HuaweiEcgReading>()
        try {
            while (buffer.remaining() >= RECORDING_HEADER) {
                val start = buffer.int.toLong() and 0xFFFFFFFFL
                val end = buffer.int.toLong() and 0xFFFFFFFFL
                if (end < start || end > nowEpochSecond) break
                val length = (buffer.int.toLong() and 0xFFFFFFFFL).takeIf { it in 1..MAX_TRACE }?.toInt() ?: 0
                buffer.position(buffer.position() + APP_VERSION + 4)
                val heartRate = buffer.short.toInt() and 0xFFFF
                buffer.position(buffer.position() + 2 + 4)
                if (length > buffer.remaining()) break
                val samples = FloatArray(length / 4) { buffer.float.takeUnless(Float::isNaN) ?: 0f }
                buffer.position(buffer.position() + length % 4)
                readings += HuaweiEcgReading(start, end, heartRate, samples)
            }
        } catch (_: BufferUnderflowException) {
            // A recording cut short: those before it stand.
        }
        return readings
    }
}
