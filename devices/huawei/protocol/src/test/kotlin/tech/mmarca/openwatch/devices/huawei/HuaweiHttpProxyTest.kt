package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The band's requests to the vendor's cloud, answered on the phone as the cloud answers what it does not serve. */
class HuaweiHttpProxyTest {

    private val id = byteArrayOf(0, 0, 0, 0, 0, 0, 0x27, 0x11)

    private fun asked(path: String, from: String = "hw.wearable.httpProxy", event: Int = 800_100_011) = HuaweiPacket(
        0x37,
        0x02,
        huaweiTlv {
            string(0x01, from)
            string(0x02, "hw.unitedevice.httpProxy")
            int(0x03, event)
            byte(0x04, 0)
            child(0x05) {
                bytes(0x01, id)
                string(0x02, path)
                string(0x04, "domainHealthdataHicloud")
                byte(0x05, 2)
                string(0x06, "{}")
            }
        }.encode(),
    )

    private fun data(answer: HuaweiTlv) = HuaweiTlv.parse(answer.bytes(0x05)!!)

    @Test
    fun `a request is answered not found, carrying its number back`() {
        val request = HuaweiHttpProxy.request(asked("/healthAlgorithm/v1/algorithm/algorithmParams?type=600001"))!!

        val answer = HuaweiHttpProxy.answer(request)

        assertEquals("hw.unitedevice.httpProxy", answer.string(0x01))
        assertEquals("hw.wearable.httpProxy", answer.string(0x02))
        assertEquals(800_100_012, answer.int(0x03))
        assertArrayEquals(id, data(answer).bytes(0x01))
        assertEquals(19_900_006, data(answer).int(0x02))
        assertEquals(404, data(answer).int(0x03))
    }

    @Test
    fun `the reports request is answered with no reports`() {
        val answer = HuaweiHttpProxy.answer(HuaweiHttpProxy.request(asked("/dataService/v1/healthDatas/personalReports/lastBest"))!!)

        assertEquals(19_900_000, data(answer).int(0x02))
        assertEquals(200, data(answer).int(0x03))
        assertEquals("""{"resultCode":0,"accumulatedReports":{},"bestReports":{}}""", data(answer).string(0x04))
    }

    @Test
    fun `another app's event, or another event, is no request`() {
        assertNull(HuaweiHttpProxy.request(asked("/x", from = "hw.watch.message.smartedge")))
        assertNull(HuaweiHttpProxy.request(asked("/x", event = 800_100_014)))
    }
}
