package tech.mmarca.openwatch.devices.huawei

import android.content.Context
import android.content.pm.PackageManager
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
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** The phone's GPS for a band's workout: read while the band asks, its fixes sent, stopped when it says or drops. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiGpsRelayTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio().apply {
        configure = { band ->
            band.commands[0x18 to 0x01] = { huaweiTlv { child(0x81) { byte(0x02, 0x1B) } } }
            band.commands[0x18 to 0x04] = { huaweiTlv { int(0x7F, 0x186A0) } }
        }
    }
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private var permitted = true
    private val context = mockk<Context> {
        every { checkSelfPermission(any()) } answers { if (permitted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED }
    }
    private val driver = object : HuaweiGpsDriver {
        var running = false
        var starts = 0

        override fun start() {
            running = true
            starts++
        }

        override fun stop() {
            running = false
        }
    }

    /** The phone's position as the fake finds it, and how often it was asked. */
    private var found: HuaweiPhoneFix? = null
    private var finds = 0
    private val position = object : HuaweiPhonePosition {
        override suspend fun find(): HuaweiPhoneFix? {
            finds++
            return found
        }
    }

    private fun TestScope.dispatchers(): DispatcherProvider {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return object : DispatcherProvider {
            override val main = dispatcher
            override val mainImmediate = dispatcher
            override val io = dispatcher
            override val default = dispatcher
        }
    }

    private suspend fun TestScope.held(relay: HuaweiGpsRelay): Pair<BleSensorDevice, FakeHuaweiBand> {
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
        return device to radio.sessions.last().first
    }

    @Test
    fun `a band whose switch is on gets each fix until its workout says stop`() = runTest {
        val relay = HuaweiGpsRelay(context, store, driver, position, held, backgroundScope, dispatchers())
        val (device, band) = held(relay)
        store.putPhoneGps(device.id, true)

        band.push(HuaweiGps.SERVICE, HuaweiGps.STATUS, huaweiTlv { byte(0x01, 1) })
        runCurrent()
        assertTrue(driver.running)
        relay.onFix(HuaweiGpsFix(1_766_000_000_000, 40.0, -3.0))
        relay.onFix(HuaweiGpsFix(1_766_000_001_000, 40.0001, -3.0))
        runCurrent()
        band.push(HuaweiGps.SERVICE, HuaweiGps.STATUS, huaweiTlv { byte(0x01, 0) })
        runCurrent()

        val fixes = band.received.filter { it.isOf(0x18, 0x03) }.map { it.tlv().child(0x81)!!.child(0x82)!! }
        assertEquals(2, fixes.size)
        // The second covers a second and about eleven metres north, all of the workout's so far.
        assertEquals(11, fixes[1].int(0x04))
        assertEquals(11, fixes[1].int(0x06))
        assertEquals(2, band.received.count { it.isOf(0x18, 0x02) && it.tlv().int(0x7F) == 0x186A0 })
        assertTrue(!driver.running)
    }

    @Test
    fun `nothing is read for a band whose switch is off, or without the permission, and a dropped link stops it`() = runTest {
        val relay = HuaweiGpsRelay(context, store, driver, position, held, backgroundScope, dispatchers())
        val (device, band) = held(relay)

        band.push(HuaweiGps.SERVICE, HuaweiGps.STATUS, huaweiTlv { byte(0x01, 1) })
        runCurrent()
        store.putPhoneGps(device.id, true)
        permitted = false
        band.push(HuaweiGps.SERVICE, HuaweiGps.STATUS, huaweiTlv { byte(0x01, 1) })
        runCurrent()
        assertEquals(0, driver.starts)

        permitted = true
        band.push(HuaweiGps.SERVICE, HuaweiGps.STATUS, huaweiTlv { byte(0x01, 1) })
        runCurrent()
        assertTrue(driver.running)
        band.drop()
        runCurrent()
        assertTrue(!driver.running)
    }

    @Test
    fun `the band is told at each link whether the phone lends its GPS, and again when its switch changes`() = runTest {
        val relay = HuaweiGpsRelay(context, store, driver, position, held, backgroundScope, dispatchers())
        val (device, band) = held(relay)

        store.putPhoneGps(device.id, true)
        relay.switched(device.id)
        runCurrent()
        permitted = false
        relay.switched(device.id)
        runCurrent()

        // Off at the link, on with the switch, off without the permission; what it takes asked once lent.
        val told = band.received.filter { it.isOf(0x18, 0x04) }.map { it.tlv() }
        assertEquals(listOf(0, 1, 0), told.map { it.byte(0x02) })
        assertTrue(told.all { it.byte(0x01) == 0xFF })
        assertEquals(1, band.received.count { it.isOf(0x18, 0x01) })
    }

    @Test
    fun `the band's ask for the phone's position is answered with it, rounded where not precise, and refused with none or the switch off`() = runTest {
        val relay = HuaweiGpsRelay(context, store, driver, position, held, backgroundScope, dispatchers())
        val (device, band) = held(relay)
        fun ask() {
            band.push(HuaweiGps.SERVICE, HuaweiGps.POSITION_ASK, huaweiTlv { byte(0x01, 2) })
            runCurrent()
        }
        fun double(bytes: ByteArray?) = java.nio.ByteBuffer.wrap(bytes!!).order(java.nio.ByteOrder.LITTLE_ENDIAN).double

        ask()
        assertEquals(0, finds)
        store.putPhoneGps(device.id, true)
        ask()
        found = HuaweiPhoneFix(1_797_768_534_000, 40.123456, -3.654321, precise = true)
        ask()
        found = HuaweiPhoneFix(1_797_768_600_000, 40.123456, -3.654321, precise = false)
        ask()

        // Refused with the switch off, without asking; refused with none found; then as found, then rounded.
        assertEquals(listOf(0x186A1, 0x186A1), band.received.filter { it.isOf(0x18, 0x06) }.map { it.tlv().int(0x7F) })
        val sent = band.received.filter { it.isOf(0x18, 0x07) }.map { it.tlv() }
        assertEquals(listOf(1_797_768_534, 1_797_768_600), sent.map { it.int(0x01) })
        assertEquals(40.123456, double(sent[0].bytes(0x02)), 1e-9)
        assertEquals(-3.654321, double(sent[0].bytes(0x03)), 1e-9)
        assertEquals(40.12, double(sent[1].bytes(0x02)), 1e-9)
        assertEquals(-3.65, double(sent[1].bytes(0x03)), 1e-9)
    }

    @Test
    fun `the band's note of a workout's start is acknowledged`() = runTest {
        val relay = HuaweiGpsRelay(context, store, driver, position, held, backgroundScope, dispatchers())
        val (_, band) = held(relay)

        band.push(HuaweiGps.SERVICE, HuaweiGps.IN_USE, huaweiTlv { byte(0x01, 1) })
        runCurrent()

        assertEquals(listOf(0x186A0), band.received.filter { it.isOf(0x18, 0x08) }.map { it.tlv().int(0x7F) })
    }
}
