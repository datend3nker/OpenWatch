package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The JSON inside a message: written in the order given, read whatever the band's order. */
class HuaweiJsonTest {

    @Test
    fun `keys are written in the order given, nested values too`() {
        val text = HuaweiJson.write(
            linkedMapOf(
                "authForm" to 0,
                "payload" to linkedMapOf("version" to linkedMapOf("minVersion" to "1.0.0"), "keyLength" to 32),
                "isDeviceLevel" to false,
                "requestId" to 1766072645123L,
                "ownerName" to "",
                "list" to listOf(1, "a", null),
            ),
        )

        assertEquals(
            """{"authForm":0,"payload":{"version":{"minVersion":"1.0.0"},"keyLength":32},"isDeviceLevel":false,""" +
                """"requestId":1766072645123,"ownerName":"","list":[1,"a",null]}""",
            text,
        )
    }

    @Test
    fun `text is escaped going out and read back coming in`() {
        val written = HuaweiJson.write(mapOf("title" to "a \"quoted\" line\nand a \\ and a tab\t"))

        assertEquals("a \"quoted\" line\nand a \\ and a tab\t", HuaweiJson.parseObject(written)["title"])
    }

    @Test
    fun `the band's text reads, spaces, numbers and its closing zero byte included`() {
        val read = HuaweiJson.parseObject(
            "{ \"message\" : 32769, \"payload\": {\"errorCode\":-3, \"ratio\": 1.5, \"ok\": true, \"none\": null," +
                " \"items\": [ {\"a\":\"\\u0041\"}, [] ] } }\u0000",
        )

        val payload = read["payload"] as Map<*, *>
        assertEquals(32769L, read["message"])
        assertEquals(-3L, payload["errorCode"])
        assertEquals(1.5, payload["ratio"])
        assertEquals(true, payload["ok"])
        assertNull(payload["none"])
        assertEquals(listOf(mapOf("a" to "A"), emptyList<Any?>()), payload["items"])
    }

    @Test
    fun `text that is not JSON is refused`() {
        for (text in listOf("", "{", "{\"a\":}", "{\"a\":1}x", "[1,]", "\"open", "{\"a\" 1}", "nul", "[1 2]")) {
            assertThrows(text, HuaweiProtocolException::class.java) { HuaweiJson.parse(text) }
        }
        assertThrows(HuaweiProtocolException::class.java) { HuaweiJson.parseObject("[1]") }
    }
}
