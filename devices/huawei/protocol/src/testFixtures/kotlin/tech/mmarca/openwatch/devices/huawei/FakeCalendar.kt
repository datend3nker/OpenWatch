package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer

/** The band's calendar app as a test sees it: its list's version, the files it took, the commands it heard. */
public class FakeCalendarApp(public var major: String = "", public var minor: Int = 0) {
    /** Each file taken: whether it was the whole list, and its entries. */
    public val files: MutableList<Pair<Boolean, List<Map<String, Any?>>>> = mutableListOf()
    public val heard: MutableList<Int> = mutableListOf()
}

/**
 * Makes this band's calendar app answer as a band's does: a ping with "listening", a sync with
 * its list's version and [mode] (2 send, 3 reset), and a file over the upload service taken as
 * its new list, whose last batch's version it keeps.
 */
public fun FakeHuaweiBand.keepCalendar(app: FakeCalendarApp, mode: Int = 2, count: Int = 50, days: Int = 7) {
    commands[HuaweiP2P.SERVICE to HuaweiP2P.COMMAND] = { asked ->
        val message = HuaweiP2P.parse(asked)!!
        when (message.command) {
            HuaweiP2P.PING -> push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, calendarAck(message, HuaweiP2P.LISTENING))
            HuaweiP2P.DATA -> {
                push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, calendarAck(message, HuaweiP2P.ACCEPTED))
                val argument = message.data!![3].toInt()
                app.heard += argument
                if (argument == 1) {
                    val ask = huaweiTlv { byte(0x01, mode); string(0x02, app.major); short(0x03, app.minor); short(0x04, count); byte(0x05, days) }
                    push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, huaweiTlv {
                        byte(0x01, HuaweiP2P.DATA)
                        short(0x02, 9)
                        string(0x03, message.destination)
                        string(0x04, message.source)
                        bytes(0x07, byteArrayOf(1) + ask.encode())
                    })
                }
            }
        }
        null
    }
    lateinit var uploads: FakeUploads
    uploads = takeFiles(unitSize = 900, pieceSize = 4000) { name ->
        val content = ByteBuffer.wrap(uploads.files.getValue(name))
        val full = content.getInt() == 0
        val entries = ArrayList<Map<String, Any?>>()
        while (content.hasRemaining()) {
            val batch = ByteArray(content.getInt()).also { content.get(it) }
            val json = HuaweiJson.parseObject(String(batch, Charsets.UTF_8))
            app.major = json["major"] as String
            app.minor = (json["minor"] as Number).toInt()
            @Suppress("UNCHECKED_CAST")
            entries += json["scheduleList"] as List<Map<String, Any?>>
        }
        app.files += full to entries
    }
}

private fun calendarAck(message: HuaweiP2PMessage, code: Int) = huaweiTlv {
    byte(0x01, HuaweiP2P.ACK)
    short(0x02, message.sequence)
    string(0x03, message.destination)
    string(0x04, message.source)
    int(0x08, code)
}
