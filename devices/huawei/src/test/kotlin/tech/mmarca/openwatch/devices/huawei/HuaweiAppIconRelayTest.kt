package tech.mmarca.openwatch.devices.huawei

import io.mockk.mockk
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.WatchNotificationPrefsStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.devices.notifications.NotificationActions
import tech.mmarca.openwatch.devices.notifications.NotificationFilter
import tech.mmarca.openwatch.devices.notifications.NotificationMsg
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** An app's icon sent to the simulated Band 11 after its first notification, as Huawei Health sends one. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiAppIconRelayTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val settings = WatchNotificationPrefsStore(FakeSharedPreferences()).apply { enabled = true }

    private val source = object : HuaweiAppIconSource {
        override fun app(packageName: String) = if (packageName == SMS) "Messages" to 7L else null

        /** The top half red, the rest clear. */
        override fun pixels(packageName: String, width: Int, height: Int) =
            IntArray(width * height) { if (it < width * height / 2) RED else 0 }
    }
    private val icons = HuaweiAppIconRelay(store, source)

    private val message = NotificationMsg(
        id = 42, packageName = SMS, appLabel = "Messages", title = "Alex", body = "See you at eight",
        whenEpochMillis = 0, categoryOrdinal = NotificationFilter.Category.SMS, removed = false, actions = emptyList(),
    )

    /** The icon app's messages from the phone, as text, and the sizes it still asks for; an icon it has is answered "has it". */
    private val heard = mutableListOf<String>()
    private val asks = ArrayDeque(listOf(152, 60, 40))
    private var has = false

    private fun TestScope.dispatchers(): DispatcherProvider {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return object : DispatcherProvider {
            override val main = dispatcher
            override val mainImmediate = dispatcher
            override val io = dispatcher
            override val default = dispatcher
        }
    }

    private suspend fun TestScope.held(): Pair<HuaweiNotificationRelay, FakeUploads> {
        lateinit var uploads: FakeUploads
        radio.configure = { band ->
            uploads = band.takeFiles()
            band.commands[HuaweiP2P.SERVICE to HuaweiP2P.COMMAND] = { asked ->
                val message = HuaweiP2P.parse(asked)!!
                if (message.destination == HuaweiAppIcons.BAND_APP && message.command == HuaweiP2P.DATA) {
                    band.push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, ack(message))
                    val text = message.data!!.toString(Charsets.UTF_8)
                    heard += text
                    band.push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, answer(message, nextAsk(text)))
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
        val relay = HuaweiNotificationRelay(settings, registry, store, held, mockk<NotificationActions>(relaxed = true), icons, backgroundScope, dispatchers())
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(relay, icons))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return relay to uploads
    }

    /** What the band's icon app answers [text]: the next size it wants, "has it" for an icon it holds, or "done". */
    private fun nextAsk(text: String): String {
        val hash = HuaweiAppIcons.hash(SMS, 7L)
        val size = asks.removeFirstOrNull()
        return when {
            has && "\"retCode\":10000" in text -> """{"msgType":6001,"msgBody":{"appPkgName":"$SMS","appInfoHash":"$hash","iconWidth":0,"iconHeight":0,"retCode":10004}}"""
            size == null -> """{"msgType":6001,"msgBody":{"appPkgName":"$SMS","retCode":10005}}"""
            else -> """{"msgType":6001,"msgBody":{"appPkgName":"$SMS","appInfoHash":"$hash","iconWidth":$size,"iconHeight":$size,"retCode":${CODES.getValue(size)}}}"""
        }
    }

    private fun ack(message: HuaweiP2PMessage) = huaweiTlv {
        byte(0x01, HuaweiP2P.ACK)
        short(0x02, message.sequence)
        string(0x03, message.destination)
        string(0x04, message.source)
        int(0x08, HuaweiP2P.ACCEPTED)
    }

    private fun answer(message: HuaweiP2PMessage, text: String) = huaweiTlv {
        byte(0x01, HuaweiP2P.DATA)
        short(0x02, message.sequence + 100)
        string(0x03, message.destination)
        string(0x04, message.source)
        string(0x05, HuaweiAppIcons.BAND_FINGERPRINT)
        string(0x06, HuaweiAppIcons.LOCAL_FINGERPRINT)
        bytes(0x07, text.toByteArray())
    }

    @Test
    fun `an app's first notification on a link brings its icon in each size the band asks for, once`() = runTest {
        val (relay, uploads) = held()

        relay.onNotification(message)
        runCurrent()
        relay.onNotification(message.copy(id = 43))
        runCurrent()

        val hash = HuaweiAppIcons.hash(SMS, 7L)
        assertEquals(listOf("${hash}_orgexamplesms_3.bin", "${hash}_orgexamplesms_1.bin", "${hash}_orgexamplesms_2.bin"), uploads.files.keys.toList())
        // Offered once, then each size confirmed, the band's "done" closing it.
        assertEquals(4, heard.size)
        assertTrue("\"retCode\":10000" in heard.first())
        assertEquals(listOf(10008, 10006, 10007), heard.drop(1).map { Regex("retCode\":(\\d+)").find(it)!!.groupValues[1].toInt() })
        val icon = ByteBuffer.wrap(uploads.files.getValue("${hash}_orgexamplesms_1.bin")).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(listOf(0x2345, 0x8888, 60, 60), List(4) { icon.short.toInt() and 0xFFFF })
        // Half red then half clear: two runs.
        assertEquals(listOf(0x23456789, RED, 1800, 0x23456789, 0, 1800), List(6) { icon.int })
        assertEquals(HuaweiAppIcons.TARGET.destinationPackage, uploads.infos.first().string(0x09))
    }

    @Test
    fun `an icon the band has is offered and nothing sent, and an app the phone does not show is not offered`() = runTest {
        has = true
        val (relay, uploads) = held()

        relay.onNotification(message)
        relay.onNotification(message.copy(id = 7, packageName = "org.example.hidden"))
        runCurrent()

        assertEquals(1, heard.size)
        assertTrue(uploads.files.isEmpty())
    }

    private companion object {
        const val SMS = "org.example.sms"
        const val RED = 0xFFFF0000.toInt()
        val CODES = mapOf(60 to 10001, 40 to 10002, 152 to 10003)
    }
}
