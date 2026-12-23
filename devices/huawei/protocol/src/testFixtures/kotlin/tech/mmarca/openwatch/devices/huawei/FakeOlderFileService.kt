package tech.mmarca.openwatch.devices.huawei

/**
 * Makes [this] band hand over route files on its older file service ([HuaweiOlderFileDownload]):
 * [routes] gives a workout's files by its number (none: no route), [files] each file by name;
 * blocks of [maxBlock] bytes go as pieces of [piece] bytes, numbered from zero in each block.
 */
public fun FakeHuaweiBand.serveOlderFiles(
    routes: (Int) -> List<String>,
    files: (String) -> ByteArray?,
    maxBlock: Int = 1024,
    piece: Int = 200,
) {
    commands[0x0A to 0x01] = { asked ->
        val number = asked.child(0x86)?.child(0x88)?.int(0x09) ?: -1
        huaweiTlv {
            child(0x8B) {
                child(0x8C) {
                    short(0x09, number)
                    string(0x0D, routes(number).joinToString(";"))
                }
            }
        }
    }
    commands[0x0A to 0x02] = {
        huaweiTlv {
            string(0x01, "1.0")
            bool(0x02, true)
            short(0x03, piece)
            short(0x04, maxBlock)
            short(0x05, 10)
        }
    }
    commands[0x0A to 0x03] = { asked ->
        huaweiTlv { int(0x02, files(asked.string(0x01)!!)?.size ?: 0) }
    }
    commands[0x0A to 0x04] = { asked ->
        val file = files(asked.string(0x01)!!) ?: ByteArray(0)
        val offset = asked.int(0x02)!!
        val size = asked.int(0x03)!!
        var at = offset
        var number = 0
        while (at < offset + size) {
            val take = minOf(piece, offset + size - at)
            pushRaw(0x0A, 0x05, byteArrayOf(number.toByte()) + file.copyOfRange(at, at + take))
            at += take
            number++
        }
        huaweiTlv { int(0x7F, 0x186A0) }
    }
    commands[0x0A to 0x06] = { null }
}
