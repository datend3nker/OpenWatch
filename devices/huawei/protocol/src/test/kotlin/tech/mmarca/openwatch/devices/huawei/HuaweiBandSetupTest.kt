package tech.mmarca.openwatch.devices.huawei

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A band told it is set up with this phone, as the vendor's app tells it at every connection. */
class HuaweiBandSetupTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    private suspend fun setUp(
        band: FakeHuaweiBand,
        capabilities: HuaweiCapabilities,
        account: String? = null,
        log: (String) -> Unit = {},
    ) = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
        HuaweiBandSetup(link, capabilities, log).complete("HUAWEI Band 11-3F7", 1_766_000_000_000, account)
    }

    private fun FakeHuaweiBand.setup() = received.filter { (it.serviceId == 0x01 && it.commandId in setOf(0x30, 0x35, 0x37, 0x3D, 0x3E, 0x3F)) || it.serviceId == 0x1A }

    @Test
    fun `a Band 11 is asked its abilities first, then told no account, the agreements, the phone's abilities, its main phone and the connection`() = runTest {
        val band = FakeHuaweiBand().apply { answerAsBand11() }

        setUp(band, Band11.CAPABILITIES)

        val sent = band.setup()
        assertEquals(listOf(0x01 to 0x37, 0x1A to 0x05, 0x01 to 0x30, 0x01 to 0x3F, 0x01 to 0x3E, 0x01 to 0x3D, 0x01 to 0x35), sent.map { it.serviceId to it.commandId })
        assertEquals(0, sent[1].tlv().byte(0x01))
        assertEquals(1, sent[1].tlv().byte(0x03))
        val agreements = sent[2].tlv().child(0x81)!!.children(0x82)
        // The licence at its 2025 version, as Huawei Health sends it; the software update statement for a watch that updates itself.
        assertEquals(listOf("user_license_agreement", "device_information_management", "software_update_service_statement"), agreements.map { it.string(0x03) })
        assertEquals(listOf("20250716-20250716-20250716-0", "20230508-20230508-0-0", "20230508-20230508-0-0"), agreements.map { it.string(0x05) })
        assertTrue(agreements.all { it.byte(0x04) == 1 && it.string(0x06) == "1766000000000" })
        assertEquals("HUAWEI Band 11-3F7", sent[4].tlv().string(0x02))
        assertEquals(1, sent[4].tlv().byte(0x01))
    }

    @Test
    fun `a band is told the Huawei ID named for it, and a band that holds another says so`() = runTest {
        val band = FakeHuaweiBand().apply {
            answerAsBand11()
            commands[0x1A to 0x05] = { huaweiTlv { byte(0x02, 1) } }
        }
        val logged = mutableListOf<String>()

        setUp(band, Band11.CAPABILITIES, account = "12345678901234567", log = { logged += it })

        val account = band.setup().single { it.serviceId == 0x1A }.tlv()
        assertEquals("12345678901234567", account.string(0x01))
        assertEquals(1, account.byte(0x03))
        assertTrue("setup: the band holds another account and asks its wearer" in logged)
        assertTrue(logged.none { "12345678901234567" in it })
    }

    @Test
    fun `a band that has none of it is told nothing, and one that does not answer is not waited on`() = runTest {
        val bare = FakeHuaweiBand()
        setUp(bare, HuaweiCapabilities.NONE)
        assertTrue(bare.setup().isEmpty())

        // No answers at all: each question is given up on, and the rest still go out.
        val silent = FakeHuaweiBand()
        setUp(silent, Band11.CAPABILITIES)
        assertEquals(7, silent.setup().size)
    }
}
