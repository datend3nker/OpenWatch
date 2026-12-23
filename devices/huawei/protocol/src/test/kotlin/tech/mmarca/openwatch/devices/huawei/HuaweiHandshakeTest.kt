package tech.mmarca.openwatch.devices.huawei

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tech.mmarca.openwatch.devices.huawei.FakeHuaweiBand.Handshake

/** Each handshake a band may ask for, end to end against the simulated band: pairing, the next session, and what is refused. */
class HuaweiHandshakeTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    /** Runs a handshake and one sealed request after it; returns what the handshake left. */
    private suspend fun open(
        band: FakeHuaweiBand,
        storedKey: ByteArray?,
        mayPair: Boolean = true,
        steps: MutableList<HuaweiHandshakeStep> = mutableListOf(),
        who: HuaweiIdentity = identity,
    ): HuaweiSessionStart {
        band.commands[0x01 to 0x08] = { huaweiTlv { byte(0x01, 87) } }
        return band.withHuaweiLink { link ->
            val start = HuaweiHandshake(link, who, band.address, storedKey, mayPair, onStep = steps::add).run()
            // The proof that both sides hold the same key: a sealed question, a sealed answer.
            assertEquals(87, link.request(0x01, 0x08, huaweiTlv { empty(0x01) }).tlv().byte(0x01))
            start
        }
    }

    private suspend fun refused(band: FakeHuaweiBand, storedKey: ByteArray?, mayPair: Boolean = true): Exception {
        try {
            open(band, storedKey, mayPair)
        } catch (refused: HuaweiProtocolException) {
            return refused
        }
        fail("the handshake went through")
        throw IllegalStateException()
    }

    @Test
    fun `a HiChain 3 band pairs under its PIN, and the token opens the next session`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)
        val steps = mutableListOf<HuaweiHandshakeStep>()

        val paired = open(band, storedKey = null, steps = steps)

        assertTrue(paired.paired)
        assertEquals(32, paired.authKey.size)
        assertArrayEquals(band.tokens[identity.androidId], paired.authKey)
        assertEquals(listOf(HuaweiHandshakeStep.GREETING, HuaweiHandshakeStep.PAIRING, HuaweiHandshakeStep.OPENING), steps)
        assertEquals(990, band.writeLimit)

        val again = FakeHuaweiBand(Handshake.HICHAIN3).also { it.tokens += band.tokens }
        val next = open(again, storedKey = paired.authKey)

        assertFalse(next.paired)
        assertArrayEquals(paired.authKey, next.authKey)
        // A session asks for no PIN and runs the exchange once.
        assertFalse(again.received.any { it.isOf(0x01, 0x2C) })
        assertEquals(3, again.received.count { it.isOf(0x01, 0x28) })
    }

    @Test
    fun `the pairing's messages name the phone as the vendor's app does`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)

        open(band, storedKey = null)

        val negotiation = band.received.first { it.isOf(0x01, 0x33) }.tlv()
        assertEquals(listOf(0x01, 0x02, 0x05, 0x03, 0x04, 0x06, 0x07), negotiation.entries.map { it.tag })
        assertEquals(4, negotiation.byte(0x01))
        assertEquals(identity.androidId, negotiation.string(0x05))
        assertEquals("Pixel", negotiation.string(0x07))
        val first = band.received.first { it.isOf(0x01, 0x28) }.tlv()
        assertEquals(1, first.byte(0x02))
        assertEquals(8, first.bytes(0x03)!!.size)
        val text = first.string(0x01)!!
        assertTrue(text.startsWith("""{"authForm":0,"payload":{"version":{"minVersion":"1.0.0","currentVersion":"2.0.16"},"isoSalt":""""))
        assertTrue(text.endsWith(""""appId":"com.huawei.health","ownerName":""}"""))
        val bind = band.received.filter { it.isOf(0x01, 0x28) }[4].tlv()
        assertEquals(2, bind.byte(0x02))
        assertTrue(bind.string(0x01)!!.contains(""""message":17,"isDeviceLevel":false}"""))
        // The session's closing step goes out under the third's number.
        assertTrue(band.received.last { it.isOf(0x01, 0x28) }.tlv().string(0x01)!!.endsWith(""""message":19}"""))
    }

    @Test
    fun `an older HiChain band pairs the same way and seals with AES-CBC`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN, classic = false)

        val paired = open(band, storedKey = null)

        assertTrue(paired.paired)
        assertFalse(paired.params.sealsWithGcm)
        // On BLE the band is not asked whether it is free.
        assertFalse(band.received.any { it.isOf(0x01, 0x16) })
        assertNull(band.received.first { it.isOf(0x01, 0x33) }.tlv().bytes(0x07))
    }

    @Test
    fun `a token the band does not know is a lost pairing, and a sync never pairs`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)

        assertTrue(refused(band, storedKey = ByteArray(32) { 5 }) is HuaweiPairingLostException)
        assertTrue(refused(band, storedKey = null, mayPair = false) is HuaweiPairingLostException)
        assertFalse(band.isSealed)
        assertTrue(band.tokens.isEmpty())
    }

    @Test
    fun `a band that refuses the exchange says so with its code`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3).apply { hiChainError = 0x3004 }

        val refusal = refused(band, storedKey = null)

        assertEquals(0x3004, (refusal as HuaweiPairingRefusedException).code)
    }

    @Test
    fun `a band busy with something else is not paired with`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3).apply { status = 4 }

        assertEquals(4, (refused(band, storedKey = null) as HuaweiBandBusyException).status)
        assertFalse(band.received.any { it.isOf(0x01, 0x33) })
    }

    @Test
    fun `a plain band on BLE is proven to, bonded with, and handed the session key`() = runTest {
        val band = FakeHuaweiBand(Handshake.PLAIN, classic = false).apply { countFrom(100) }

        val paired = open(band, storedKey = null)

        assertTrue(paired.paired)
        assertEquals(16, paired.authKey.size)
        assertArrayEquals(band.keptKey, paired.authKey)
        assertEquals(listOf(0x01, 0x13, 0x0F, 0x0E), band.received.filter { it.serviceId == 0x01 }.map { it.commandId }.take(4))
        val bondParams = band.received.first { it.isOf(0x01, 0x0F) }.tlv()
        assertEquals("123456", bondParams.string(0x03))
        assertEquals("FF:FF:FF:12:34:56", bondParams.string(0x07))
        // The key travels under an IV that counts on from the band's number.
        assertEquals("00000065", band.received.first { it.isOf(0x01, 0x0E) }.tlv().bytes(0x07)!!.copyOfRange(12, 16).huaweiHex())
    }

    @Test
    fun `a plain band that holds the key is sent none again`() = runTest {
        val band = FakeHuaweiBand(Handshake.PLAIN, classic = false)
        val key = open(band, storedKey = null).authKey
        val again = FakeHuaweiBand(Handshake.PLAIN, classic = false).apply { keptKey = key }

        val next = open(again, storedKey = key)

        assertFalse(next.paired)
        assertFalse(again.received.any { it.isOf(0x01, 0x0E) })
    }

    @Test
    fun `over Classic the plain handshake ends at the proof`() = runTest {
        val key = ByteArray(16) { (it + 9).toByte() }
        val band = FakeHuaweiBand(Handshake.PLAIN, classic = true).apply { keptKey = key }

        open(band, storedKey = key)

        assertEquals(listOf(0x01, 0x16, 0x13, 0x08), band.received.map { it.commandId })
    }

    @Test
    fun `a plain band of every auth version, and one that seals with AES-GCM`() = runTest {
        for (version in 1..4) {
            assertNotNull(open(FakeHuaweiBand(Handshake.PLAIN, classic = false, authVersion = version), storedKey = null))
        }
        val gcm = FakeHuaweiBand(Handshake.PLAIN, classic = false, encryptMethod = 1)

        assertTrue(open(gcm, storedKey = null).params.sealsWithGcm)
    }

    @Test
    fun `a HiChain Lite band is proven to under its PIN and handed the key under the proof's own`() = runTest {
        for (algo in 0..1) {
            val band = FakeHuaweiBand(Handshake.LITE, classic = false, authAlgo = algo)

            val paired = open(band, storedKey = null)

            assertArrayEquals(band.keptKey, paired.authKey)
            assertEquals(listOf(0x01, 0x33, 0x2C, 0x13, 0x0F, 0x0E), band.received.map { it.commandId }.take(6))
            assertEquals(algo, band.received.first { it.isOf(0x01, 0x13) }.tlv().byte(0x03))
            assertEquals(2, band.received.first { it.isOf(0x01, 0x33) }.tlv().byte(0x01))
        }
    }

    @Test
    fun `a band that proves nothing back is refused`() = runTest {
        // A band of another auth version answers a proof this one does not expect.
        val band = FakeHuaweiBand(Handshake.PLAIN, classic = false)
        band.commands.clear()
        val wrong = object : HuaweiTransport by band {
            override suspend fun write(frame: ByteArray) {
                // The proof arrives damaged, so the band's check of it fails.
                val damaged = if (frame.size > 6 && frame[5] == 0x13.toByte()) HuaweiFrames.encode(0x01, 0x13, huaweiTlv {
                    bytes(0x01, ByteArray(32))
                    bytes(0x02, ByteArray(18))
                }.encode()).single() else frame
                band.write(damaged)
            }
        }

        val refusal = try {
            wrong.withHuaweiLink { link -> HuaweiHandshake(link, identity, band.address, null, mayPair = true).run() }
            null
        } catch (refused: HuaweiProtocolException) {
            refused
        }

        assertTrue(refusal is HuaweiPairingRefusedException)
        assertFalse(band.isSealed)
    }

    @Test
    fun `an answer may come in pieces as small as a narrow radio's`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3, sliceSize = 0xF4).apply { deliverIn = 20 }

        val paired = open(band, storedKey = null)

        // The phone's own messages were cut to the band's slice size: the JSON of a step takes several.
        assertTrue(paired.paired)
        assertEquals(0xF4, paired.params.sliceSize)
    }

    @Test
    fun `two phones pair with one band, each under its own id`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)
        val other = HuaweiIdentity("FEDCBA9876543210FEDCBA9876543210", "FF:FF:FF:65:43:21", "Other")

        val first = open(band, storedKey = null)
        val second = open(band, storedKey = null, who = other)

        assertEquals(setOf(identity.androidId, other.androidId), band.tokens.keys)
        assertFalse(first.authKey.contentEquals(second.authKey))
    }
}
