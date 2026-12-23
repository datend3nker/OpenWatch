package tech.mmarca.openwatch.devices.huawei

import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a band is asked once its session is open, against the answers a real Band 11 gave. */
class HuaweiDeviceConfigTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiDeviceConfig) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
        body(HuaweiDeviceConfig(link))
    }

    @Test
    fun `a band names its model and software, and no serial number is asked for by name`() = runTest {
        val band = FakeHuaweiBand().apply { answerAsBand11() }

        val info = session(band) { it.bandInfo() }

        assertEquals("Candy-B19FB", info.model)
        assertEquals("6.0.0.125(SP7C00M02)", info.softwareVersion)
        assertEquals("CDY-B19", info.name)
        assertNull(info.hardwareVersion)
    }

    @Test
    fun `the clock is set in seconds with the zone as hours and minutes, west of UTC flagged`() = runTest {
        assertEquals("010465800000" + "02020100", HuaweiDeviceConfig.timeBody(0x65800000, ZoneOffset.ofHours(1)).encode().huaweiHex())
        assertEquals("0202051E", HuaweiDeviceConfig.timeBody(0, ZoneOffset.ofHoursMinutes(5, 30)).encode().huaweiHex().takeLast(8))
        assertEquals("02028300", HuaweiDeviceConfig.timeBody(0, ZoneOffset.ofHours(-3)).encode().huaweiHex().takeLast(8))
        // Half past three west: the minutes are not negative.
        assertEquals("0202831E", HuaweiDeviceConfig.timeBody(0, ZoneOffset.ofHoursMinutes(-3, -30)).encode().huaweiHex().takeLast(8))
        val band = FakeHuaweiBand().apply { answerAsBand11() }

        val bandTime = session(band) { it.setClock(1_766_000_000, ZoneOffset.UTC) }

        assertEquals(1_766_000_000L, bandTime)
    }

    @Test
    fun `the battery is a level, and a charging flag when the band sends one`() = runTest {
        val band = FakeHuaweiBand().apply { answerAsBand11(battery = 64) }

        val battery = session(band) { it.battery() }

        assertEquals(64, battery.percent)
        assertNull(battery.charging)
        assertEquals(true, HuaweiDeviceConfig.battery(huaweiTlv { byte(0x01, 80); byte(0x03, 1) }).charging)
        // A band that sends only its batteries one by one reports no single level.
        assertNull(HuaweiDeviceConfig.battery(huaweiTlv { bytes(0x02, byteArrayOf(50, 60)) }).percent)
    }

    @Test
    fun `a Band 11 is asked for its services, their commands, its newer abilities and its file bits`() = runTest {
        val band = FakeHuaweiBand().apply { answerAsBand11() }

        val read = session(band) { it.capabilities() }

        // Exactly what the band flags, for every command the question names.
        for ((service, asked) in HuaweiCommandTable.COMMANDS) {
            for (command in asked) {
                assertEquals("%02x/%02x".format(service, command), Band11.CAPABILITIES.supports(service, command), read.supports(service, command))
            }
        }
        assertTrue(read.supports(0x18, 0x02))
        assertTrue(read.supports(0x17, 0x08))
        assertFalse(read.supports(0x08, 0x02))
        assertFalse(read.hasService(0x03))
        // A service the band has with none of the commands asked about.
        assertTrue(read.hasService(0x2B))
        assertTrue(read.expands(143))
        assertTrue(read.expands(235))
        assertFalse(read.expands(29))
        assertFalse(read.expands(100_000))
        assertTrue(read.sleepOnFileService && read.stressOnFileService && read.routesOnFileService)
        assertEquals(listOf(0x02, 0x03, 0x37, 0x31), band.received.filter { it.serviceId == 0x01 && it.commandId in setOf(0x02, 0x03, 0x37, 0x31) }.map { it.commandId }.distinct())
    }

    @Test
    fun `a band with narrow frames is asked about its commands in several questions`() = runTest {
        val band = FakeHuaweiBand(sliceSize = 0xF4).apply { answerAsBand11() }

        val read = session(band) { it.capabilities() }

        val questions = band.received.filter { it.isOf(0x01, 0x03) }
        assertTrue(questions.size > 1)
        assertTrue(questions.all { it.tlv().child(0x81)!!.encode().size <= HuaweiDeviceConfig.maxCommandsBody(0xF4) })
        assertTrue(read.supports(0x35, 0x03))
        assertTrue(read.supports(0x01, 0x37))
    }

    @Test
    fun `an older band without the newer abilities is not asked for them`() = runTest {
        val band = FakeHuaweiBand(FakeHuaweiBand.Handshake.PLAIN, classic = false).apply { answerAsBand11() }
        val answered = band.commands.getValue(0x01 to 0x03)
        // The band flags nothing of service 1 past its basics.
        band.commands[0x01 to 0x03] = { asked ->
            val answer = answered(asked)!!
            huaweiTlv {
                child(0x81) {
                    var first = true
                    for (entry in answer.child(0x81)!!.entries) {
                        if (entry.tag == 0x04 && first) {
                            bytes(0x04, ByteArray(entry.value.size))
                            first = false
                        } else {
                            bytes(entry.tag, entry.value)
                        }
                    }
                }
            }
        }

        val read = session(band) { it.capabilities() }

        assertFalse(band.received.any { it.isOf(0x01, 0x37) || it.isOf(0x01, 0x31) })
        assertFalse(read.expands(143))
        assertEquals(0, read.fileBits)
    }

    @Test
    fun `what a band can do is kept as a line of text and read back`() {
        val text = Band11.CAPABILITIES.encode()

        val read = HuaweiCapabilities.decode(text)!!

        assertEquals(text, read.encode())
        assertTrue(read.supports(0x07, 0x0B))
        assertTrue(read.hasService(0x2B))
        assertTrue(read.expands(206))
        assertEquals(0x0E, read.fileBits)
        for (damaged in listOf("", "2|01:01|00|00", "1|01:0|00|00", "1|zz:01|00|00", "1|01:01|0|00", "1|01:01|00")) {
            assertNull(damaged, HuaweiCapabilities.decode(damaged))
        }
        assertFalse(HuaweiCapabilities.NONE.supports(0x01, 0x07))
    }

    @Test
    fun `what a band can do reads as one line of services, set bits and file bits`() {
        val capabilities = HuaweiCapabilities(mapOf(0x34 to setOf(0x01), 0x07 to setOf(0x0B, 0x0A)), byteArrayOf(0x05, 0x00, 0x01), 0x0E)

        assertEquals("services 07:0A,0B 34:01; expand bits 0 2 16; file bits 0E", capabilities.summary())
        assertEquals("services ; expand bits none; file bits 00", HuaweiCapabilities.NONE.summary())
    }
}
