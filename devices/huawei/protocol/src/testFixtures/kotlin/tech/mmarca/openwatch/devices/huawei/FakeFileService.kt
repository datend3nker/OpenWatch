package tech.mmarca.openwatch.devices.huawei

/**
 * Makes [this] band hand over files on its newer file service: [files] by the kind asked for,
 * in blocks of [maxBlock] bytes sent as data messages of [burst] bytes, block requests answered
 * unsealed when [unsealedBlocks] (as a band says some take them).
 */
public fun FakeHuaweiBand.serveFiles(
    files: (HuaweiFileType, HuaweiTlv) -> ByteArray?,
    maxBlock: Int = 4096,
    burst: Int = 990,
    unsealedBlocks: Boolean = false,
    fileId: Int = 3,
) {
    var current = ByteArray(0)
    commands[0x2C to 0x01] = { asked ->
        val type = HuaweiFileType.entries.first { it.code == asked.byte(0x02) }
        val file = files(type, asked)
        current = file ?: ByteArray(0)
        huaweiTlv {
            string(0x01, asked.string(0x01)!!)
            byte(0x02, type.code)
            byte(0x03, fileId)
            int(0x04, if (file == null) -1 else current.size)
        }
    }
    commands[0x2C to 0x03] = {
        huaweiTlv {
            byte(0x01, fileId)
            byte(0x02, 10)
            short(0x03, burst)
            int(0x04, maxBlock)
            bool(0x05, unsealedBlocks)
        }
    }
    commands[0x2C to 0x04] = { asked ->
        val offset = asked.int(0x02)!!
        val size = asked.int(0x03)!!
        var at = offset
        while (at < offset + size) {
            val take = minOf(burst, offset + size - at)
            val block = byteArrayOf(
                fileId.toByte(), (at shr 24).toByte(), (at shr 16).toByte(), (at shr 8).toByte(), at.toByte(), 0,
            ) + current.copyOfRange(at, at + take)
            pushRaw(0x2C, 0x05, block, sealed = !unsealedBlocks)
            at += take
        }
        null
    }
    commands[0x2C to 0x06] = { null }
}
