package tech.mmarca.openwatch.devices.huawei

import io.mockk.mockk
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.devices.media.PhoneMediaCommand
import tech.mmarca.openwatch.devices.media.PhoneMediaSource
import tech.mmarca.openwatch.devices.media.PhoneMediaState
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** The band's music screen, over a held link to the simulated band, against a phone player. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiPhoneControlsListenerTest {

    private class FakeMedia : PhoneMediaSource {
        var now: PhoneMediaState? = PhoneMediaState(artist = "A", title = "One", playing = true, volumeLevel = 6, volumeMax = 25)
        val owners = mutableMapOf<String, (PhoneMediaState?) -> Unit>()
        val performed = mutableListOf<PhoneMediaCommand>()
        val volumes = mutableListOf<Int>()

        override fun hasAccess(): Boolean = true
        override fun start(owner: String, onChanged: (PhoneMediaState?) -> Unit): Boolean {
            owners[owner] = onChanged
            onChanged(now)
            return true
        }
        override fun stop(owner: String) {
            owners.remove(owner)
        }
        override fun current(): PhoneMediaState? = now
        override fun perform(command: PhoneMediaCommand) {
            performed += command
        }
        override fun setVolume(level: Int) {
            volumes += level
        }

        fun change(state: PhoneMediaState) {
            now = state
            owners.values.toList().forEach { it(state) }
        }
    }

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val media = FakeMedia()
    private val listener = HuaweiPhoneControlsListener(media, mockk(relaxed = true))

    /** A band added and its link held, served by the music listener; the band as the phone reached it. */
    private suspend fun TestScope.heldBand(): FakeHuaweiBand {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val found = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(found, "Band") as HuaweiOnboardOutcome.Succeeded).device
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(listener))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return radio.sessions.last().first
    }

    private fun FakeHuaweiBand.titlesShown() =
        received.filter { it.isOf(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_INFO) }.map { it.tlv().string(0x02) }

    private fun FakeHuaweiBand.buttonAnswers() = received.count { it.isOf(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_BUTTON) }

    @Test
    fun `while the link is held the band's music screen follows the phone's player, in the phone's own volume steps`() = runTest {
        val band = heldBand()

        media.change(PhoneMediaState(artist = "A", title = "Two", playing = true, volumeLevel = 6, volumeMax = 25))
        runCurrent()
        // The same again is not sent twice.
        media.change(PhoneMediaState(artist = "A", title = "Two", playing = true, volumeLevel = 6, volumeMax = 25))
        runCurrent()

        assertEquals(listOf("One", "Two"), band.titlesShown())
        val last = band.received.last { it.isOf(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_INFO) }.tlv()
        assertEquals(25, last.byte(0x04))
        assertEquals(6, last.byte(0x05))
    }

    @Test
    fun `a volume the band's crown sets is the phone's, and answered`() = runTest {
        val band = heldBand()

        band.push(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_BUTTON, huaweiTlv { byte(0x02, 11) })
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(listOf(11), media.volumes)
        assertTrue(media.performed.isEmpty())
        assertEquals(1, band.buttonAnswers())
    }

    @Test
    fun `a button is carried out, and a screen left with no volume is not answered`() = runTest {
        val band = heldBand()

        band.push(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_BUTTON, huaweiTlv { byte(0x01, 4) })
        band.push(HuaweiPhoneControls.MUSIC, HuaweiPhoneControls.MUSIC_BUTTON, huaweiTlv { byte(0x01, 100) })
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(listOf(PhoneMediaCommand.NEXT), media.performed)
        assertEquals(1, band.buttonAnswers())
    }
}
