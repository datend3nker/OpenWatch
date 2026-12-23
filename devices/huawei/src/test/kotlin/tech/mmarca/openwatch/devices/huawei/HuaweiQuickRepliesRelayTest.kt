package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** The band's quick replies sent over a held link to the simulated Band 11, as its home app takes them. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiQuickRepliesRelayTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val context = mockk<Context> { every { getString(R.string.huawei_quick_replies_default) } returns "OK\nYes\nThanks" }

    /** Each list the band's home app was sent, in order; a connect clears the band's list, as on a Band 11. */
    private val lists = mutableListOf<List<String>>()
    private var connects = 0

    private fun TestScope.relay(): HuaweiQuickRepliesRelay {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val dispatchers = object : DispatcherProvider {
            override val main = dispatcher
            override val mainImmediate = dispatcher
            override val io = dispatcher
            override val default = dispatcher
        }
        return HuaweiQuickRepliesRelay(context, store, held, backgroundScope, dispatchers)
    }

    private suspend fun TestScope.holdBand(relay: HuaweiQuickRepliesRelay): String {
        radio.configure = { band ->
            band.commands[HuaweiP2P.SERVICE to HuaweiP2P.COMMAND] = { asked ->
                val message = HuaweiP2P.parse(asked)!!
                if (message.destination == HuaweiQuickReplies.BAND_APP && message.command == HuaweiP2P.DATA) {
                    band.push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, ack(message))
                    val body = HuaweiTlv.parse(message.data!!)
                    when (body.int(0x01)) {
                        CONNECT -> {
                            connects++
                            band.push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, bandList(message))
                        }
                        UPDATE -> lists += body.child(0x82)!!.children(0x83).map { it.string(0x04)!! }
                    }
                }
                null
            }
        }
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val found = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(found, "Band") as HuaweiOnboardOutcome.Succeeded).device
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(relay))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return device.id
    }

    private fun ack(message: HuaweiP2PMessage) = huaweiTlv {
        byte(0x01, HuaweiP2P.ACK)
        short(0x02, message.sequence)
        string(0x03, message.destination)
        string(0x04, message.source)
        int(0x08, HuaweiP2P.ACCEPTED)
    }

    /** The home app's answer to a connect, as a Band 11 gave it: the connect's code and its list, empty. */
    private fun bandList(message: HuaweiP2PMessage) = huaweiTlv {
        byte(0x01, HuaweiP2P.DATA)
        short(0x02, 1)
        string(0x03, message.destination)
        string(0x04, message.source)
        string(0x05, HuaweiQuickReplies.BAND_FINGERPRINT)
        string(0x06, HuaweiQuickReplies.LOCAL_FINGERPRINT)
        bytes(0x07, huaweiTlv {
            int(0x01, CONNECT)
            child(0x82) {}
        }.encode())
    }

    @Test
    fun `a band that takes a list gets the default one at its link, after a connect`() = runTest {
        holdBand(relay())

        assertEquals(1, connects)
        assertEquals(listOf(listOf("OK", "Yes", "Thanks")), lists)
    }

    @Test
    fun `a list saved goes to a held band at once and is kept for the next link, and an empty one brings the default back`() = runTest {
        val relay = relay()
        val deviceId = holdBand(relay)

        assertTrue(relay.save(deviceId, "Running late\n\n  Call you soon "))
        runCurrent()
        assertEquals(listOf("Running late", "Call you soon"), lists.last())
        assertEquals("Running late\nCall you soon", relay.text(deviceId))

        assertTrue(relay.save(deviceId, ""))
        runCurrent()
        assertEquals(listOf("OK", "Yes", "Thanks"), lists.last())
        assertEquals(3, connects)
    }

    @Test
    fun `with no band held a list is kept, not sent`() = runTest {
        val relay = relay()
        assertFalse(relay.save("band", "On my way"))
        assertEquals("On my way", relay.text("band"))
        assertTrue(lists.isEmpty())
    }

    private companion object {
        const val CONNECT = 7003
        const val UPDATE = 7002
    }
}
