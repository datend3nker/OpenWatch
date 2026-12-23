package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.LiveReadingKind
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** The band's live heart rate over a held link to the simulated band, as an app's recording collects it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiLiveHeartRateStreamTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val stream = HuaweiLiveHeartRateStream(held)

    /** A band added and its link held; the band as the phone reached it, and the device. */
    private suspend fun TestScope.heldBand(): Pair<FakeHuaweiBand, BleSensorDevice> {
        radio.configure = { band ->
            band.commands[HuaweiLiveHeartRate.SERVICE to HuaweiLiveHeartRate.SWITCH] = { huaweiTlv { int(0x7F, 100_000) } }
        }
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val found = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(found, "Band") as HuaweiOnboardOutcome.Succeeded).device
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, emptySet())
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return radio.sessions.last().first to device
    }

    private fun FakeHuaweiBand.switches() =
        received.filter { it.isOf(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.SWITCH) }.map { it.tlv().byte(0x01) }

    private fun reading(bpm: Int, epochSecond: Int) = huaweiTlv {
        child(0x81) { child(0x82) { byte(0x03, bpm); int(0x04, epochSecond); byte(0x05, 1) } }
    }

    @Test
    fun `while collected the band streams its heart rate, switched on over the held link and off when let go`() = runTest {
        val (band, device) = heldBand()
        val readings = mutableListOf<LiveReading>()

        val collecting = backgroundScope.launch { stream.readings(device.id).collect { readings += it } }
        runCurrent()
        band.push(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.READINGS, reading(75, 1_797_760_861))
        band.push(HuaweiLiveHeartRate.SERVICE, HuaweiLiveHeartRate.READINGS, reading(81, 1_797_760_866))
        runCurrent()
        collecting.cancel()
        runCurrent()

        assertEquals(listOf(75.0, 81.0), readings.map { it.value })
        assertEquals(LiveReadingKind.HEART_RATE, readings.first().kind)
        assertEquals(1_797_760_861_000L, readings.first().atMillis)
        assertEquals(listOf(1, 2), band.switches())
    }
}
