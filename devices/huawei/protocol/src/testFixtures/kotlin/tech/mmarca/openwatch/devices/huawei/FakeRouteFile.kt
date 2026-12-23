package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One step of a simulated route: seconds and metres east and north from the point before, the altitude in whole metres. */
public class FakeRouteStep(
    public val seconds: Int,
    public val east: Float,
    public val north: Float,
    public val altitude: Int = 0,
    public val paused: Boolean = false,
)

/**
 * A route file as a band writes it ([HuaweiRouteFile]): the start at [startSecond], [latitude]
 * and [longitude] in degrees, then [steps]; the points carry an altitude when [withAltitude].
 * A last record of filler follows, as the parser takes a point only while more than one is left.
 */
public fun huaweiRouteFile(
    startSecond: Long,
    latitude: Double,
    longitude: Double,
    steps: List<FakeRouteStep>,
    withAltitude: Boolean = true,
): ByteArray {
    val headerSize = if (withAltitude) 70 else 62
    val pointSize = if (withAltitude) 19 else 15
    val buffer = ByteBuffer.allocate(headerSize + (steps.size + 1) * pointSize).order(ByteOrder.LITTLE_ENDIAN)
    buffer.position(0x20)
    buffer.put(if (withAltitude) 0x03 else 0x01)
    buffer.putInt(startSecond.toInt())
    buffer.putDouble(longitude)
    buffer.putDouble(latitude)
    if (withAltitude) buffer.putDouble(steps.firstOrNull()?.altitude?.toDouble() ?: 0.0)
    buffer.position(headerSize)
    for (step in steps) {
        buffer.putShort(step.seconds.toShort())
        buffer.putShort(0)
        buffer.putFloat(step.east)
        buffer.putFloat(step.north)
        buffer.put(0)
        buffer.put(0)
        buffer.put(if (step.paused) 1 else 0)
        if (withAltitude) {
            buffer.putShort(step.altitude.toShort())
            buffer.putShort(0)
        }
    }
    return buffer.array()
}
