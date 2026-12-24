package tech.mmarca.openwatch.devices.huawei

import java.io.ByteArrayOutputStream

/** Builds sleep sequence files as a band writes them, for tests. */
public object SleepFiles {

    /** A figure of a night's summary: its number in the series, its kind and its bytes. */
    public class Figure(public val id: Int, public val kind: Int, public val value: ByteArray)

    public fun int(id: Int, value: Int): Figure = Figure(id, 1, byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte()))

    public fun long(id: Int, value: Long): Figure = Figure(id, 3, ByteArray(8) { (value shr (8 * (7 - it))).toByte() })

    public fun double(id: Int, value: Double): Figure = long(id, java.lang.Double.doubleToLongBits(value)).let { Figure(id, 6, it.value) }

    /** One record: its time range, its summary's figures and its stage runs (seconds and stage code). */
    public class Night(public val start: Int, public val end: Int, public val figures: List<Figure>, public val runs: List<Pair<Int, Int>>)

    public fun file(nights: List<Night>, fileType: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        val records = nights.map(::record)
        out.write(int4(records.sumOf { it.size }))
        out.write(int4(700013))
        out.write(byteArrayOf((fileType shr 8).toByte(), fileType.toByte(), 0, 1))
        out.write(ByteArray(20))
        records.forEach(out::write)
        return out.toByteArray()
    }

    private fun record(night: Night): ByteArray {
        val summary = huaweiTlv {
            child(0x81) {
                for (figure in night.figures) {
                    child(0x82) {
                        int(0x03, figure.id)
                        byte(0x04, figure.kind)
                        bytes(0x05, figure.value)
                    }
                }
            }
        }.encode()
        val details = ByteArrayOutputStream()
        for ((seconds, stage) in night.runs) {
            details.write(byteArrayOf(seconds.toByte(), (seconds shr 8).toByte(), (seconds shr 16).toByte(), (seconds shr 24).toByte(), stage.toByte(), 0, 0, 0))
        }
        val out = ByteArrayOutputStream()
        out.write(int4(night.start))
        out.write(int4(night.end))
        out.write(byteArrayOf(1, 2, (summary.size shr 8).toByte(), summary.size.toByte()))
        out.write(int4(details.size()))
        out.write(ByteArray(16))
        out.write(summary)
        details.writeTo(out)
        return out.toByteArray()
    }

    private fun int4(value: Int) = byteArrayOf((value shr 24).toByte(), (value shr 16).toByte(), (value shr 8).toByte(), value.toByte())
}
