package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.security.MessageDigest

/** What a band took over the file upload service: each file by name, and each file's info as the phone named it. */
public class FakeUploads {
    public val files: MutableMap<String, ByteArray> = mutableMapOf()
    public val infos: MutableList<HuaweiTlv> = mutableListOf()
}

/**
 * Makes this band take files as a band does: it answers the file's name, asks for its hash, says
 * it takes [unitSize]-byte units ([plain]: not sealed), asks for [pieceSize] bytes at a time, and
 * says when it has the whole file. [refuse] answers the name with that code instead.
 */
public fun FakeHuaweiBand.takeFiles(
    unitSize: Int = 300,
    pieceSize: Int = 1000,
    plain: Boolean = false,
    refuse: Int? = null,
    onTaken: (name: String) -> Unit = {},
): FakeUploads {
    val uploads = FakeUploads()
    var name = ""
    var buffer = ByteArray(0)
    var asked = 0
    var received = 0
    var hashed = false
    fun askNext() {
        if (asked >= buffer.size) {
            push(0x28, 0x07, huaweiTlv { byte(0x02, 1) })
            return
        }
        val size = minOf(pieceSize, buffer.size - asked)
        push(0x28, 0x05, huaweiTlv { byte(0x01, FILE_ID); int(0x02, asked); int(0x03, size) })
        asked += size
    }
    commands[0x28 to 0x02] = { info ->
        uploads.infos += info
        if (refuse != null) {
            huaweiTlv { int(0x7F, refuse) }
        } else {
            name = info.string(0x01).orEmpty()
            buffer = ByteArray(info.int(0x02) ?: 0)
            asked = 0
            received = 0
            push(0x28, 0x03, huaweiTlv { byte(0x01, FILE_ID) })
            huaweiTlv { int(0x7F, 100_000) }
        }
    }
    commands[0x28 to 0x03] = { hash ->
        hashed = hash.byte(0x01) == FILE_ID && hash.bytes(0x03)?.size == 32
        push(0x28, 0x04, huaweiTlv {
            byte(0x01, FILE_ID)
            string(0x02, "2.0")
            byte(0x03, 0)
            byte(0x04, 0)
            int(0x05, unitSize)
            int(0x06, pieceSize)
            byte(0x07, 0)
            int(0x08, 0)
            byte(0x09, if (plain) 1 else 0)
        })
        null
    }
    commands[0x28 to 0x04] = {
        askNext()
        null
    }
    rawReceived = { packet ->
        val unit = ByteBuffer.wrap(packet.body)
        unit.get()
        unit.get()
        val place = unit.getInt()
        val length = unit.remaining()
        unit.get(buffer, place, length)
        received += length
        if (received >= asked) askNext()
    }
    commands[0x28 to 0x07] = {
        val digestMatches = hashed && buffer.isNotEmpty()
        if (digestMatches) {
            uploads.files[name] = buffer.copyOf()
            onTaken(name)
        }
        null
    }
    return uploads
}

/** The SHA-256 of [bytes], as the band checks a file by it. */
public fun sha256Of(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

private const val FILE_ID = 5
