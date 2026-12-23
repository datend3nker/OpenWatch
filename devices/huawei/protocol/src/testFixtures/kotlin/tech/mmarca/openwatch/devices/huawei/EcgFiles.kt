package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ECG files as a band writes them ([HuaweiEcgFile]), for a band to serve. */
public object EcgFiles {
    private const val PACKAGE = "hw.watch.health.ecganalysis"

    /** [readings] in version 0 of the file, each with [trailing] bytes past its last whole sample. */
    public fun file(readings: List<HuaweiEcgReading>, version: Int = 0, trailing: Int = 0): ByteArray {
        val name = PACKAGE.toByteArray()
        val size = 32 + name.size + readings.sumOf { 56 + it.samples.size * 4 + trailing }
        val out = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN)
        out.putInt(0x01020304).putShort(1).putShort(version.toShort()).put(name.size.toByte()).put(ByteArray(23)).put(name)
        for (reading in readings) {
            out.putInt(reading.startEpochSecond.toInt()).putInt(reading.endEpochSecond.toInt()).putInt(reading.samples.size * 4 + trailing)
            out.put("1.0.0.18".toByteArray().copyOf(32))
            out.putInt(0).putShort(reading.averageHeartRate.toShort()).putShort(0).putInt(0)
            reading.samples.forEach { out.putFloat(it) }
            out.put(ByteArray(trailing))
        }
        return out.array()
    }
}
