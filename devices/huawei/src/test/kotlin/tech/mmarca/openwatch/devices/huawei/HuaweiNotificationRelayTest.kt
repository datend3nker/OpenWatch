package tech.mmarca.openwatch.devices.huawei

import io.mockk.mockk
import io.mockk.verify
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
import tech.mmarca.openwatch.data.repository.WatchNotificationPrefsStore
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.devices.notifications.NotificationActionMsg
import tech.mmarca.openwatch.devices.notifications.NotificationActionRole
import tech.mmarca.openwatch.devices.notifications.NotificationActions
import tech.mmarca.openwatch.devices.notifications.NotificationFilter
import tech.mmarca.openwatch.devices.notifications.NotificationMsg
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** The phone's notifications on a band over its held link, and the band's answers carried out on the phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiNotificationRelayTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val settings = WatchNotificationPrefsStore(FakeSharedPreferences()).apply { enabled = true }
    private val actions = mockk<NotificationActions>(relaxed = true)

    private val message = NotificationMsg(
        id = 42, packageName = "org.example.sms", appLabel = "Messages", title = "Alex", body = "See you at eight",
        whenEpochMillis = 0, categoryOrdinal = NotificationFilter.Category.SMS, removed = false,
        actions = listOf(NotificationActionMsg(index = 0, title = "Reply", isReply = true, fireableFromBackground = true)),
    )

    private fun TestScope.dispatchers(): DispatcherProvider {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return object : DispatcherProvider {
            override val main = dispatcher
            override val mainImmediate = dispatcher
            override val io = dispatcher
            override val default = dispatcher
        }
    }

    /** Pairs a band, holds its link with the relay answering it, and returns the relay and the band. */
    private suspend fun TestScope.held(): Pair<HuaweiNotificationRelay, FakeHuaweiBand> {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val band = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded).device
        val relay = HuaweiNotificationRelay(settings, registry, store, held, actions, HuaweiAppIconRelay(store, mockk()), backgroundScope, dispatchers())
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(relay))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return relay to radio.sessions.last().first
    }

    @Test
    fun `a notification goes to the band, and its removal takes it off`() = runTest {
        val (relay, band) = held()

        assertTrue(relay.hasTarget())
        relay.onNotification(message)
        runCurrent()
        relay.onNotification(message.copy(removed = true))
        runCurrent()

        val sent = band.received.single { it.isOf(0x02, 0x01) }.tlv()
        assertEquals(0x02, sent.byte(0x02))
        assertEquals("42", sent.string(0x18))
        assertEquals("42", band.received.single { it.isOf(0x02, 0x06) }.tlv().string(0x03))
    }

    @Test
    fun `an app the wearer silenced, or a band switched off for notifications, sends nothing`() = runTest {
        val (relay, band) = held()
        settings.setBlocked("org.example.sms", true)

        relay.onNotification(message)
        runCurrent()
        settings.setBlocked("org.example.sms", false)
        store.putShowsNotifications(registry.devices.single().id, false)
        relay.onNotification(message)
        runCurrent()

        assertFalse(band.received.any { it.isOf(0x02, 0x01) })
        assertFalse(relay.hasTarget())
    }

    @Test
    fun `a reply typed on the band is sent from the phone, and acknowledged`() = runTest {
        val (relay, band) = held()
        relay.onNotification(message)
        runCurrent()

        band.push(0x02, 0x10, huaweiTlv { byte(0x01, 2); byte(0x02, 1); string(0x04, "42"); string(0x06, "On my way") })
        runCurrent()

        verify { actions.perform(42, 0, "On my way") }
        assertEquals(0xFF, band.received.last { it.isOf(0x02, 0x10) }.tlv().byte(0x07))
    }

    @Test
    fun `a call is sent as one, answered from the band, and taken down when it ends`() = runTest {
        val (relay, band) = held()
        val call = message.copy(
            id = 7, packageName = "com.android.dialer", title = "Alex", body = "600 000 000", categoryOrdinal = NotificationFilter.Category.INCOMING_CALL,
            actions = listOf(
                NotificationActionMsg(0, "Decline", false, true, NotificationActionRole.DECLINE_CALL),
                NotificationActionMsg(1, "Answer", false, true, NotificationActionRole.ANSWER_CALL),
            ),
        )

        relay.onNotification(call)
        runCurrent()
        band.push(0x04, 0x01, huaweiTlv { byte(0x01, 2) })
        runCurrent()
        relay.onNotification(call.copy(removed = true))
        runCurrent()

        assertEquals(0x01, band.received.first { it.isOf(0x02, 0x01) }.tlv().byte(0x02))
        verify { actions.perform(7, 1, null) }
        val end = band.received.last { it.isOf(0x02, 0x01) }.tlv()
        assertEquals(0x0C, end.byte(0x02))
        // Nothing of the call's own: with its key, the band took the end for the call again.
        assertTrue(0x19 !in end && 0x1A !in end && 0x11 !in end)
    }
}
