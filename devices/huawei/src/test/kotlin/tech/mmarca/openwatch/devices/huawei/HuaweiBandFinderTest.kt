package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** Finding a band from the phone, over its held link. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiBandFinderTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val finder = HuaweiBandFinder(sessions, store)

    /** Pairs a band and holds its link, and returns it with the simulated band. */
    private suspend fun TestScope.held(): Pair<BleSensorDevice, FakeHuaweiBand> {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val band = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded).device
        backgroundScope.launch {
            sessions.hold(device) { link ->
                held.put(device.id, link)
                link.awaitLost()
            }
        }
        runCurrent()
        return device to radio.sessions.last().first
    }

    private fun FakeHuaweiBand.alerts() = received.filter { it.isOf(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG) }
        .map { it.tlv().child(0x83)!!.child(0x84)!!.byte(0x06) }

    @Test
    fun `the band alerts until the phone stops it`() = runTest {
        val (device, band) = held()
        val stop = CompletableDeferred<Unit>()

        val found = async { finder.find(device, stop) }
        runCurrent()
        assertEquals(listOf(2), band.alerts())
        stop.complete(Unit)

        assertTrue(found.await())
        assertEquals(listOf(2, 1), band.alerts())
    }

    @Test
    fun `the alert ends when the wearer stops it on the band, or after a minute`() = runTest {
        val (device, band) = held()

        val stoppedOnBand = async { finder.find(device, CompletableDeferred()) }
        runCurrent()
        band.push(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG, HuaweiDataSync.config(HuaweiFindBand.BAND_APP, "phone", listOf(HuaweiDataSyncConfig(HuaweiFindBand.CONFIG_ID, 4))))
        runCurrent()
        assertTrue(stoppedOnBand.isCompleted)

        val timedOut = async { finder.find(device, CompletableDeferred()) }
        runCurrent()
        advanceTimeBy(60_001)
        runCurrent()
        assertTrue(timedOut.await())
        assertEquals(listOf(2, 1, 2, 1), band.alerts())
    }

    @Test
    fun `a band that never said it can be found is not asked`() = runTest {
        val device = BleSensorDevice(
            id = "band", displayName = "Band", address = "64:79:24:8A:A3:F7", bluetoothName = null, capabilities = emptySet(),
            enabled = true, wheelCircumferenceMm = null, addedAt = Instant.EPOCH,
        )

        assertFalse(finder.find(device, CompletableDeferred()))
        assertTrue(radio.sessions.isEmpty())
    }
}
