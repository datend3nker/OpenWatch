package tech.mmarca.openwatch.devices.huawei

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tech.mmarca.openwatch.devices.huawei.FakeHuaweiBand.Handshake

/** A session's requests: matched by command, one at a time, and what the link does when the band is silent or gone. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiLinkTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiLink) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, storedKey = null, mayPair = true).run()
        body(link)
    }

    @Test
    fun `a request is sealed on the way out and its answer opened on the way in`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)
        band.commands[0x07 to 0x0A] = { asked -> huaweiTlv { short(0x02, asked.int(0x03)!! + 1) } }

        val answer = session(band) { link ->
            assertTrue(link.isSealed)
            link.request(0x07, 0x0A, huaweiTlv { int(0x03, 41) })
        }

        assertEquals(42, answer.tlv().int(0x02))
        assertEquals(41, band.received.last().tlv().int(0x03))
    }

    @Test
    fun `a refusal in plain marks the session revoked, and one within the session does not`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)
        band.commands[0x17 to 0x07] = { huaweiTlv { int(0x7F, HuaweiLink.REVOKED) } }
        band.commands[0x01 to 0x08] = { huaweiTlv { byte(0x01, 50) } }

        session(band) { link ->
            // The band has no workouts to list: refused, sealed, within the session.
            link.request(0x17, 0x07, huaweiTlv { empty(0x01) })
            assertFalse(link.isRevoked)

            band.revoked = true
            val answer = link.request(0x01, 0x08, huaweiTlv { empty(0x01) })
            assertEquals(HuaweiLink.REVOKED, answer.tlv().int(0x7F))
            assertTrue(link.isRevoked)
        }
    }

    @Test
    fun `a long message crosses in slices both ways`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3, sliceSize = 0x40)
        val long = ByteArray(700) { it.toByte() }
        band.commands[0x02 to 0x01] = { asked -> huaweiTlv { bytes(0x10, asked.bytes(0x10)!!.reversedArray()) } }

        val answer = session(band) { link -> link.request(0x02, 0x01, huaweiTlv { bytes(0x10, long) }) }

        assertEquals(long.reversedArray().toList(), answer.tlv().bytes(0x10)!!.toList())
    }

    @Test
    fun `a band that does not answer costs the request its time, and no later request its answer`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)
        band.silent += 0x01 to 0x08
        band.commands[0x01 to 0x08] = { huaweiTlv { byte(0x01, 50) } }
        band.commands[0x01 to 0x07] = { huaweiTlv { string(0x0A, "Candy") } }

        session(band) { link ->
            try {
                link.request(0x01, 0x08, huaweiTlv { empty(0x01) }, timeout = 2.seconds)
                fail("answered")
            } catch (silent: HuaweiTimeoutException) {
                // As it should.
            }
            // The late answer arrives while another request waits: it is not taken for that one's.
            val unasked = async { link.unsolicited.first() }
            val product = async { link.request(0x01, 0x07, huaweiTlv { empty(0x0A) }) }
            band.push(0x01, 0x08, huaweiTlv { byte(0x01, 50) })

            assertEquals("Candy", product.await().tlv().string(0x0A))
            assertTrue(unasked.await().isOf(0x01, 0x08))
        }
    }

    @Test
    fun `what the band sends of its own accord is handed on, opened`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)

        session(band) { link ->
            val heard = async { link.unsolicited.first() }
            advanceUntilIdle()
            band.push(0x0B, 0x01, huaweiTlv { bool(0x01, true) })

            val packet = heard.await()
            assertTrue(packet.isOf(0x0B, 0x01))
            assertEquals(true, packet.tlv().bool(0x01))
        }
    }

    @Test
    fun `before the session is sealed nothing unasked is handed on`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)

        band.withHuaweiLink { link ->
            var heard = false
            val listening = launch { link.unsolicited.collect { heard = true } }
            advanceUntilIdle()
            band.push(0x0B, 0x01, huaweiTlv { bool(0x01, true) }, sealed = false)
            // A request after it shows the reader has been past the unasked message.
            link.request(HuaweiLinkParams.SERVICE, HuaweiLinkParams.COMMAND, HuaweiLinkParams.request(), sealed = false)
            advanceUntilIdle()

            assertFalse(heard)
            listening.cancel()
        }
    }

    @Test
    fun `a link that drops fails the request that waits and every one after`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)
        band.silent += 0x01 to 0x08

        session(band) { link ->
            val waiting = async {
                try {
                    link.request(0x01, 0x08, huaweiTlv { empty(0x01) }, timeout = 60.seconds)
                    null
                } catch (lost: HuaweiLinkLostException) {
                    lost
                }
            }
            // Only as far as the request's sending: its time is not let run out.
            runCurrent()
            band.drop()

            assertTrue(waiting.await() is HuaweiLinkLostException)
            try {
                link.request(0x01, 0x08, huaweiTlv { empty(0x01) })
                fail("sent on a dropped link")
            } catch (lost: HuaweiLinkLostException) {
                // As it should.
            }
        }
    }

    @Test
    fun `a sealed message cannot be sent before the session`() = runTest {
        val band = FakeHuaweiBand(Handshake.HICHAIN3)

        band.withHuaweiLink { link ->
            try {
                link.request(0x01, 0x08, huaweiTlv { empty(0x01) })
                fail("sealed without a key")
            } catch (unsealed: HuaweiProtocolException) {
                assertFalse(link.isSealed)
            }
        }
    }
}
