package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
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
import tech.mmarca.openwatch.devices.core.RecordingPhase
import tech.mmarca.openwatch.devices.core.RecordingProgress
import tech.mmarca.openwatch.devices.core.ShownRecording
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** Another app's run shown on the simulated Band 11, over the held link. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiLinkedWorkoutRunnerTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private var now = 1_797_761_646_000L
    private val runner = HuaweiLinkedWorkoutRunner(held, store, { now }, { 42L })
    private val progress = MutableStateFlow<RecordingProgress?>(null)
    private val run = ShownRecording(exerciseType = 56, startedAtMillis = 1_797_761_646_000L, progress = progress.filterNotNull())

    /** A held band; [showing] is the wearer's switch for showing another app's workout on it. */
    private suspend fun TestScope.heldBand(showing: Boolean = true): Pair<FakeHuaweiBand, BleSensorDevice> {
        radio.configure = { band ->
            val done = { _: HuaweiTlv -> huaweiTlv { int(0x7F, 100_000) } }
            for (command in listOf(HuaweiLinkedWorkout.STATUS, HuaweiLinkedWorkout.PREPARE, HuaweiLinkedWorkout.LINK, HuaweiLinkedWorkout.CONTROL)) {
                band.commands[HuaweiLinkedWorkout.WORKOUT to command] = done
            }
            band.commands[HuaweiLiveHeartRate.SERVICE to HuaweiLiveHeartRate.SWITCH] = done
        }
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val found = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(found, "Band") as HuaweiOnboardOutcome.Succeeded).device
        store.putShowsPhoneWorkout(device.id, showing)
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

    /** The workout's messages the band received, in order: its command, and the operation or switch it carried. */
    private fun FakeHuaweiBand.workout(): List<String> = received.mapNotNull { packet ->
        when {
            packet.isOf(0x17, 0x01) -> "start/pause/resume/stop".split('/')[packet.tlv().child(0x81)!!.byte(0x02)!! - 1]
            packet.isOf(0x17, 0x12) -> "link ${packet.tlv().byte(0x01)}"
            packet.isOf(0x17, 0x15) -> "prepare"
            packet.isOf(0x17, 0x03) -> "status"
            packet.isOf(0x19, 0x01) -> "heart rate ${packet.tlv().byte(0x01)}"
            else -> null
        }
    }

    private fun FakeHuaweiBand.phasesShown(): List<Int> = received.filter { it.isOf(0x37, 0x03) }.mapNotNull { packet ->
        packet.tlv().takeIf { it.string(0x01) == HuaweiLinkedWorkout.PHONE_APP }?.child(0x86)?.children(0x87)
            ?.firstOrNull { it.int(0x08) == 0x02FB0322 }?.byte(0x09)
    }

    private fun running(elapsed: Long, phase: RecordingPhase = RecordingPhase.RUNNING) =
        RecordingProgress(atMillis = now, phase = phase, elapsedSeconds = elapsed, distanceMetres = elapsed * 0.5)

    @Test
    fun `another app's run is started on the band once it says where it stands, fed each second, paused and ended with it`() = runTest {
        val (band, device) = heldBand()
        val showing = backgroundScope.launch { runner.show(device, run) }
        runCurrent()
        assertTrue(band.workout().isEmpty())

        progress.value = running(1)
        runCurrent()
        now += 1_000
        progress.value = running(2)
        advanceTimeBy(1_000)
        runCurrent()
        progress.value = running(2, RecordingPhase.PAUSED)
        advanceTimeBy(1_000)
        runCurrent()
        progress.value = running(2, RecordingPhase.STOPPED)
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(
            listOf("status", "prepare", "link 1", "start", "heart rate 1", "heart rate 2", "pause", "link 0", "stop", "heart rate 2", "link 0"),
            band.workout(),
        )
        assertEquals(listOf(1, 1, 2, 3), band.phasesShown())
        assertTrue(showing.isCompleted)
        assertEquals(listOf(1_797_761_646L), store.linkedWorkouts(device.id))
    }

    @Test
    fun `while it shows the workout, the band's cadence is passed on, steps a minute`() = runTest {
        val (band, device) = heldBand()
        val cadence = mutableListOf<Double>()
        backgroundScope.launch { runner.cadence(device.id).collect { cadence += it.value } }
        backgroundScope.launch { runner.show(device, run) }
        progress.value = running(1)
        runCurrent()

        band.push(0x37, 0x03, huaweiTlv {
            string(0x01, HuaweiLinkedWorkout.BAND_APP)
            string(0x02, HuaweiLinkedWorkout.PHONE_APP)
            int(0x03, 0xC354)
            child(0x86) { child(0x87) { int(0x08, 0x02FB02F1); short(0x09, 91) } }
        })
        runCurrent()

        assertEquals(listOf(91.0), cadence)
    }

    @Test
    fun `a session let go before its end has the band end the workout`() = runTest {
        val (band, device) = heldBand()
        val showing = backgroundScope.launch { runner.show(device, run) }
        progress.value = running(1)
        runCurrent()

        showing.cancel()
        runCurrent()

        assertEquals("stop", band.workout().last { it in setOf("start", "stop") })
    }

    @Test
    fun `a workout the band cannot show, such as a swim, is not started`() = runTest {
        val (band, device) = heldBand()

        runner.show(device, ShownRecording(exerciseType = 74, startedAtMillis = 0, progress = progress.filterNotNull()))

        assertTrue(band.workout().isEmpty())
    }

    @Test
    fun `a band switched off for it shows no other app's workout, and says so to the apps`() = runTest {
        val (band, device) = heldBand(showing = false)

        assertTrue(runner.can(device))
        assertFalse(runner.shows(device))
        runner.show(device, ShownRecording(exerciseType = 56, startedAtMillis = 0, progress = progress.filterNotNull()))

        assertTrue(band.workout().isEmpty())
    }
}
