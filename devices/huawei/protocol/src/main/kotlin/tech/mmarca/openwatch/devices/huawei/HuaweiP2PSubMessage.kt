package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/** A sub-message as some band apps take them inside P2P data: its kind and its body. */
public class HuaweiSubMessage(public val type: Int, public val body: ByteArray)

/**
 * The sub-message some band apps (the track and fitness apps) take inside P2P data: a 36-byte
 * header of little-endian ints, its kind, a version (1), the whole length, a zero and the
 * message's number, then padding; then the body.
 */
public object HuaweiP2PSubMessage {
    private const val HEADER = 36
    private const val VERSION = 1
    private val numbers = AtomicInteger()

    /** A number for the next message, as the vendor's app counts them: from 1, wrapping at a million. */
    public fun nextNumber(): Int = numbers.updateAndGet { (it + 1) % 1_000_000 }

    public fun encode(type: Int, messageId: Int, body: ByteArray): ByteArray =
        ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(type)
            .putInt(VERSION)
            .putInt(HEADER + body.size)
            .putInt(0)
            .putInt(messageId)
            .array() + body

    /** The sub-message in [data]; null for one too short or whose length does not read. */
    public fun decode(data: ByteArray): HuaweiSubMessage? {
        if (data.size < HEADER) return null
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val type = buffer.getInt(0)
        val length = buffer.getInt(8).takeIf { it in HEADER..data.size } ?: return null
        return HuaweiSubMessage(type, data.copyOfRange(HEADER, length))
    }
}
