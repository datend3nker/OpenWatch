package tech.mmarca.openwatch.devices.huawei

/**
 * The band's requests to the vendor's cloud, which it asks the phone to make for it: DataSync
 * events from the band's `hw.wearable.httpProxy` to the phone's `hw.unitedevice.httpProxy`, each
 * answered by an event the other way. A Band 11 asks about half a minute into a session (an
 * algorithm's parameters, the wearer's best reports), and every 30 seconds after for what failed.
 *
 * The phone never reaches the cloud. A request is answered as the cloud answered the vendor's
 * app for one it does not serve (404), which the band takes and asks again later; the reports
 * one with no reports, as the cloud answers a wearer without any.
 */
public object HuaweiHttpProxy {
    public const val COMMAND: Int = 0x02

    /** A request: its number, which the answer carries back, and the address asked for. */
    public class Request(public val id: ByteArray, public val path: String)

    /** The request [packet] carries, or null when it carries none. */
    public fun request(packet: HuaweiPacket): Request? {
        if (!packet.isOf(HuaweiDataSync.SERVICE, COMMAND)) return null
        val event = packet.tlv()
        if (event.string(0x01) != BAND_APP || event.int(0x03) != REQUEST) return null
        val data = event.bytes(0x05)?.let(HuaweiTlv::parse) ?: return null
        return Request(id = data.bytes(0x01) ?: return null, path = data.string(0x02).orEmpty())
    }

    /** The answer to [request], made on the phone. */
    public fun answer(request: Request): HuaweiTlv {
        val reports = request.path.substringBefore('?') == REPORTS_PATH
        return huaweiTlv {
            string(0x01, PHONE_APP)
            string(0x02, BAND_APP)
            int(0x03, ANSWER)
            byte(0x04, 0)
            child(0x05) {
                bytes(0x01, request.id)
                int(0x02, if (reports) DONE else HTTP_FAILED)
                short(0x03, if (reports) HTTP_OK else HTTP_NOT_FOUND)
                string(0x04, if (reports) NO_REPORTS else "")
                byte(0x05, 0)
                string(0x06, if (reports) JSON_HEADERS else "{}")
            }
        }
    }

    private const val BAND_APP = "hw.wearable.httpProxy"
    private const val PHONE_APP = "hw.unitedevice.httpProxy"
    private const val REQUEST = 800_100_011
    private const val ANSWER = 800_100_012
    private const val DONE = 19_900_000
    private const val HTTP_FAILED = 19_900_006
    private const val HTTP_OK = 200
    private const val HTTP_NOT_FOUND = 404
    private const val REPORTS_PATH = "/dataService/v1/healthDatas/personalReports/lastBest"
    private const val NO_REPORTS = """{"resultCode":0,"accumulatedReports":{},"bestReports":{}}"""
    private const val JSON_HEADERS = """{"Content-Type":"application/json; charset=utf-8"}"""
}
