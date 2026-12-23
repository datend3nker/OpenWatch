package tech.mmarca.openwatch.devices.huawei

/**
 * One message, whole: the service and command it belongs to and its body, which is tagged values
 * ([tlv]) for all but the few commands that carry a file's bytes as they are ([isRaw]).
 */
public class HuaweiPacket(
    public val serviceId: Int,
    public val commandId: Int,
    public val body: ByteArray,
) {
    /** A file's or an update's data block: bytes with a layout of their own, not tagged values. */
    public val isRaw: Boolean get() = (serviceId to commandId) in RAW

    /** The body as tagged values. */
    public fun tlv(): HuaweiTlv = HuaweiTlv.parse(body)

    public fun isOf(serviceId: Int, commandId: Int): Boolean = this.serviceId == serviceId && this.commandId == commandId

    /**
     * A bare result code (tag 0x7F and nothing else): mostly the band's answer to something sent
     * to it, though a band asks for the weather with one too.
     */
    public val isStatusOnly: Boolean
        get() = !isRaw && runCatching { tlv().entries.singleOrNull()?.tag == STATUS }.getOrDefault(false)

    private companion object {
        val RAW = setOf(0x0A to 0x05, 0x28 to 0x06, 0x2C to 0x05, 0x1C to 0x05)
        const val STATUS = 0x7F
    }
}

/**
 * The frames a message travels in.
 *
 * Whole: `5A`, the length of what follows up to the checksum (two bytes), `00`, the service, the
 * command, the body, and a CRC-16 (XMODEM) of all before it. A message too long for the band's
 * slice size goes in slices: `5A`, the length, the slice's place (1 first, 2 middle, 3 last), its
 * number from zero, then the service and command in the first slice only, a piece of the body,
 * and the checksum.
 */
public object HuaweiFrames {
    public const val MAGIC: Byte = 0x5A

    /** What a band takes before it has said otherwise. */
    public const val DEFAULT_SLICE_SIZE: Int = 0xF4

    private const val HEADER = 5
    private const val FOOTER = 2

    /** The frames of one message for a band whose frames hold [sliceSize] bytes. */
    public fun encode(serviceId: Int, commandId: Int, body: ByteArray, sliceSize: Int = DEFAULT_SLICE_SIZE): List<ByteArray> {
        val room = sliceSize - HEADER - FOOTER
        require(room > 2) { "a slice holds more than its own header" }
        if (body.size + 2 <= room) return listOf(whole(serviceId, commandId, body))
        val frames = ArrayList<ByteArray>()
        var at = 0
        var number = 0
        while (at < body.size) {
            val first = number == 0
            val head = if (first) 2 else 0
            // A frame is as long as the slice size allows or as what is left needs, the first one's
            // two bytes of service and command counted out of its share.
            val frameSize = minOf(sliceSize, body.size - at + HEADER + FOOTER)
            val take = frameSize - HEADER - FOOTER - head
            val last = at + take == body.size
            val place = when {
                last -> 3
                first -> 1
                else -> 2
            }
            val frame = ByteArray(frameSize)
            frame[0] = MAGIC
            putShort(frame, 1, 2 + head + take)
            frame[3] = place.toByte()
            frame[4] = number.toByte()
            if (first) {
                frame[5] = serviceId.toByte()
                frame[6] = commandId.toByte()
            }
            body.copyInto(frame, HEADER + head, at, at + take)
            putShort(frame, frame.size - FOOTER, crc16(frame, frame.size - FOOTER))
            frames += frame
            at += take
            number++
        }
        return frames
    }

    private fun whole(serviceId: Int, commandId: Int, body: ByteArray): ByteArray {
        val frame = ByteArray(6 + body.size + FOOTER)
        frame[0] = MAGIC
        putShort(frame, 1, 3 + body.size)
        frame[3] = 0
        frame[4] = serviceId.toByte()
        frame[5] = commandId.toByte()
        body.copyInto(frame, 6)
        putShort(frame, frame.size - FOOTER, crc16(frame, frame.size - FOOTER))
        return frame
    }

    /** CRC-16/XMODEM of the first [length] bytes of [bytes]. */
    public fun crc16(bytes: ByteArray, length: Int = bytes.size): Int {
        var crc = 0
        for (index in 0 until length) {
            crc = crc xor ((bytes[index].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    private fun putShort(into: ByteArray, at: Int, value: Int) {
        into[at] = (value shr 8).toByte()
        into[at + 1] = value.toByte()
    }
}

/**
 * Puts the band's messages back together from what the link hands over: a read may hold part of
 * a frame or several, and a long message comes in slices. One reader serves one link; a frame
 * that does not check is an error, after which the reader starts clean.
 */
public class HuaweiFrameReader {
    private var pending = ByteArray(0)
    private var sliced: ByteArray? = null

    /** Takes the next bytes off the link and returns the messages they complete, in order. */
    public fun feed(bytes: ByteArray): List<HuaweiPacket> {
        pending += bytes
        val packets = ArrayList<HuaweiPacket>()
        try {
            while (true) {
                val packet = next() ?: break
                packet.value?.let(packets::add)
            }
        } catch (malformed: HuaweiProtocolException) {
            pending = ByteArray(0)
            sliced = null
            throw malformed
        }
        return packets
    }

    /** One frame off the front: null when there is not a whole one yet, a null value for a slice that ends no message. */
    private fun next(): Taken? {
        val data = pending
        if (data.isEmpty()) return null
        if (data[0] != HuaweiFrames.MAGIC) throw HuaweiProtocolException("a frame does not start as one")
        if (data.size < 3) return null
        val length = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
        val total = 3 + length + 2
        if (data.size < total) return null
        if (length < 3) throw HuaweiProtocolException("a frame too short to name a command")
        val checksum = ((data[total - 2].toInt() and 0xFF) shl 8) or (data[total - 1].toInt() and 0xFF)
        if (HuaweiFrames.crc16(data, total - 2) != checksum) throw HuaweiProtocolException("a frame's checksum is wrong")
        pending = data.copyOfRange(total, data.size)
        val place = data[3].toInt()
        if (place !in 1..3) return Taken(packet(data.copyOfRange(4, total - 2)))
        val piece = data.copyOfRange(5, total - 2)
        val joined = if (place == 1) piece else (sliced ?: ByteArray(0)) + piece
        if (place != 3) {
            sliced = joined
            return Taken(null)
        }
        sliced = null
        return Taken(packet(joined))
    }

    private fun packet(payload: ByteArray): HuaweiPacket {
        if (payload.size < 2) throw HuaweiProtocolException("a message without a command")
        return HuaweiPacket(
            serviceId = payload[0].toInt() and 0xFF,
            commandId = payload[1].toInt() and 0xFF,
            body = payload.copyOfRange(2, payload.size),
        )
    }

    private class Taken(val value: HuaweiPacket?)
}
