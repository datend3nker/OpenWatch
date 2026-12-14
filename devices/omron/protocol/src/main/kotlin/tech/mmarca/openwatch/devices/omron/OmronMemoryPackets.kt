package tech.mmarca.openwatch.devices.omron

/** What the monitor answered a memory command with. */
public sealed interface OmronReply {

    /** The answer to an open or a write: [type] is the command's with its top bit set. */
    public data class Control(val type: Int, val address: Int, val result: Int) : OmronReply

    /** The [data] read at [address]. */
    public class Block(public val address: Int, public val data: ByteArray) : OmronReply

    /** A read the monitor would not serve, and its [code]. */
    public data class ReadRefused(val address: Int, val code: Int) : OmronReply

    /** The end of the session: the answer to a close ([code] 0 is accepted), or the monitor's refusal of a command. */
    public data class Ended(val code: Int) : OmronReply
}

/**
 * The memory protocol the session's sealed frames carry. A command is its length, a two-byte
 * type, a two-byte address (big-endian), a data length, the data, a zero and the byte that
 * makes the XOR of the whole frame zero. An answer has the same shape, its type the command's
 * with the top bit set; `8f 00` ends the session, whether as the answer to a close or as a
 * refusal.
 */
public object OmronMemoryPackets {
    public const val TYPE_OPENED: Int = 0x8000
    public const val TYPE_BLOCK: Int = 0x8100
    public const val TYPE_WRITTEN: Int = 0x81C0
    public const val TYPE_ENDED: Int = 0x8F00
    private const val HEADER = 6
    private const val MIN_FRAME = 8

    /** Starts a session. */
    public fun open(): ByteArray = frame(0x00, 0x00, 0x0000, 0x10)

    /** Ends a session; with [failed], tells the monitor the session went wrong. */
    public fun close(failed: Boolean = false): ByteArray =
        if (failed) bytes(0x08, 0x0F, 0xFF, 0xFF, 0xFF, 0x00, 0x00, 0xF8) else frame(0x0F, 0x00, 0x0000, 0x00)

    public fun read(address: Int, size: Int): ByteArray = frame(0x01, 0x00, address, size)

    public fun write(address: Int, data: ByteArray): ByteArray = frame(0x01, 0xC0, address, data.size, data)

    /** The type the answer to [command] carries. */
    public fun replyType(command: ByteArray): Int {
        val first = command[1].toInt() and 0xFF
        return if (first == 0x0F) TYPE_ENDED else ((first or 0x80) shl 8) or (command[2].toInt() and 0xFF)
    }

    /** The address [command] names, which its answer repeats. */
    public fun address(command: ByteArray): Int = ((command[3].toInt() and 0xFF) shl 8) or (command[4].toInt() and 0xFF)

    /** [frame] read, or null for one that is short, cut, or whose checksum does not hold. */
    public fun parse(frame: ByteArray): OmronReply? {
        if (frame.size < MIN_FRAME || frame[0].toInt() and 0xFF != frame.size) return null
        if (frame.fold(0) { xor, byte -> xor xor (byte.toInt() and 0xFF) } != 0) return null
        fun u(index: Int) = frame[index].toInt() and 0xFF
        val type = (u(1) shl 8) or u(2)
        val address = (u(3) shl 8) or u(4)
        val length = u(5)
        return when (type) {
            TYPE_BLOCK -> when {
                // A read the monitor will not serve: the header alone, with its reason.
                length > 0 && frame.size == MIN_FRAME && u(HEADER) != 0 -> OmronReply.ReadRefused(address, u(HEADER))
                frame.size < length + MIN_FRAME -> null
                else -> OmronReply.Block(address, frame.copyOfRange(HEADER, HEADER + length))
            }
            TYPE_ENDED -> OmronReply.Ended(u(HEADER))
            // The result is the byte before the checksum; an open's answer carries the product's index ahead of it.
            else -> OmronReply.Control(type, address, u(frame.size - 2))
        }
    }

    private fun frame(type: Int, subtype: Int, address: Int, length: Int, data: ByteArray = ByteArray(0)): ByteArray {
        val frame = ByteArray(MIN_FRAME + data.size)
        frame[0] = frame.size.toByte()
        frame[1] = type.toByte()
        frame[2] = subtype.toByte()
        frame[3] = (address ushr 8).toByte()
        frame[4] = address.toByte()
        frame[5] = length.toByte()
        data.copyInto(frame, HEADER)
        frame[frame.size - 1] = frame.fold(0) { xor, byte -> xor xor (byte.toInt() and 0xFF) }.toByte()
        return frame
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
