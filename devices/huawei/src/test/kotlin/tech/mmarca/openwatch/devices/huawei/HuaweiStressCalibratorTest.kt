package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.BodyProfileRepository
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.data.repository.contract.HuaweiPhonePreferences
import tech.mmarca.openwatch.devices.core.DailyGoal
import tech.mmarca.openwatch.devices.core.SharedGoals
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** A band's stress measuring: calibrated from a minute of its beats, switched on from that, and switched off. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiStressCalibratorTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())

    /** Whether the simulated band sends its beats when its rhythm test starts, and whether it says it reads the mood. */
    private var beats = true
    private var readsMood = true

    /** What the band answers to the stress switch alone (no score with it): Huawei Health's way, done on a band that measures without a calibration. */
    private var aloneAnswer = 0x186A0
    private val radio = FakeHuaweiRadio().apply {
        configure = { band ->
            if (!readsMood) {
                // The Band 11's abilities without the mood's (bit 206, the seventh of its 26th byte).
                val expand = Band11.EXPAND.copyOf().also { it[25] = (it[25].toInt() and 0x40.inv()).toByte() }
                band.commands[0x01 to 0x37] = { huaweiTlv { bytes(0x01, expand) } }
            }
            for (setting in listOf(0x01 to 0x04, 0x0C to 0x01) + listOf(0x01, 0x02, 0x16, 0x17, 0x24).map { 0x07 to it }) {
                band.commands[setting] = { huaweiTlv { int(0x7F, 0x186A0) } }
            }
            band.commands[0x20 to 0x09] = { asked -> huaweiTlv { int(0x7F, if (asked.bytes(0x02) == null && asked.byte(0x01) == 1) aloneAnswer else 0x186A0) } }
            band.commands[HuaweiStress.RHYTHM_SERVICE to HuaweiStress.RHYTHM_SWITCH] = { asked ->
                if (asked.byte(0x01) == 3 && beats) band.push(HuaweiStress.RHYTHM_SERVICE, HuaweiStress.RHYTHM_BEATS, STEADY_BEATS)
                null
            }
        }
    }
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val settings = HuaweiSettingsService(
        store, held,
        object : BodyProfileRepository {
            override fun declared() = BodyProfile(birthYear = 1990, weightKg = 70.0, heightCm = 172.0, sex = null)
            override suspend fun resolve() = declared()
        },
        object : SharedGoals {
            override fun current(): Map<DailyGoal, Int?> = emptyMap()
            override fun set(goal: DailyGoal, value: Int?) = Unit
        },
        object : HuaweiPhonePreferences { override val imperialUnits = false },
        { HuaweiPhoneFormats("en-GB", hours24 = true, dateOrder = HuaweiDateOrder.DAY_FIRST) },
        { LocalDate.of(2026, 12, 19) },
    )

    private fun TestScope.calibrator() = HuaweiStressCalibrator(registry, sessions, settings) { NOW_MILLIS + testScheduler.currentTime }

    /** Pairs a band and holds its link, and returns it with the simulated band of the held link. */
    private suspend fun TestScope.held(): Pair<BleSensorDevice, FakeHuaweiBand> {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val band = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded).device
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(settings))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return device to radio.sessions.last().first
    }

    private fun FakeHuaweiBand.sent(serviceId: Int, commandId: Int) = received.filter { it.isOf(serviceId, commandId) }

    private fun FakeHuaweiBand.moodSwitches() = sent(HuaweiDataSync.SERVICE, HuaweiDataSync.CONFIG)
        .filter { it.tlv().string(0x02) == "hw.watch.health.emotion" }
        .map { HuaweiTlv.parse(HuaweiDataSync.configs(it.tlv()).single().data!!).byte(0x01) }

    @Test
    fun `a minute of the band's beats calibrates it, and its stress measuring goes on from them`() = runTest {
        val (device, band) = held()
        assertTrue(settings.takesStress(device.id))
        assertNull(store.choices(device.id).autoStress)
        // Never chosen: the band was told nothing of stress with its other settings.
        assertTrue(band.sent(0x20, 0x09).isEmpty())
        val countdown = ArrayList<Int>()

        val outcome = calibrator().calibrate(device.id) { countdown += it } as HuaweiStressOutcome.Calibrated

        assertEquals((60 downTo 0).toList(), countdown)
        // The test was started, and stopped after the minute.
        assertEquals(listOf(3, 4), band.sent(0x19, 0x01).map { it.tlv().byte(0x01) })
        val on = band.sent(0x20, 0x09).single().tlv()
        assertEquals(1, on.byte(0x01))
        assertEquals(outcome.score, on.byte(0x02))
        assertEquals(48, on.bytes(0x03)!!.size)
        assertEquals(((NOW_MILLIS + 60_000) / 1000).toInt(), on.int(0x04))
        assertEquals(HuaweiStressScore.level(outcome.score), outcome.level)
        // A Band 11 reads the mood, switched on with it.
        assertEquals(listOf(1), band.moodSwitches())
        assertEquals(true, store.choices(device.id).autoStress)
        assertTrue(settings.stressCalibrated(device.id))

        // Another choice does not send the calibration again.
        settings.save(device.id, store.choices(device.id).copy(autoSpo2 = false))
        assertEquals(1, band.sent(0x20, 0x09).size)

        // Off: a band that reads the mood is switched off there alone.
        settings.save(device.id, store.choices(device.id).copy(autoStress = false))
        assertEquals(listOf(1, 0), band.moodSwitches())
        assertEquals(1, band.sent(0x20, 0x09).size)
    }

    @Test
    fun `a band that reads no mood has its stress switched on and off by the stress command alone`() = runTest {
        readsMood = false
        val (device, band) = held()

        assertTrue(calibrator().calibrate(device.id) {} is HuaweiStressOutcome.Calibrated)
        settings.save(device.id, store.choices(device.id).copy(autoStress = false))

        assertEquals(listOf(1, 2), band.sent(0x20, 0x09).map { it.tlv().byte(0x01) })
        assertTrue(band.moodSwitches().isEmpty())

        // On again, from the calibration kept: no new measurement.
        settings.save(device.id, store.choices(device.id).copy(autoStress = true))
        assertEquals(listOf(1, 2, 1), band.sent(0x20, 0x09).map { it.tlv().byte(0x01) })
        assertEquals(2, band.sent(0x19, 0x01).size)
    }

    @Test
    fun `a band that takes the switch alone is switched on with it, no calibration, and again on each link`() = runTest {
        val (device, band) = held()

        assertEquals(HuaweiStressSwitch.ON, settings.switchStressOn(device.id))

        val on = band.sent(0x20, 0x09).single().tlv()
        assertEquals(1, on.byte(0x01))
        assertNull(on.bytes(0x02))
        assertEquals(true, store.choices(device.id).autoStress)
        assertTrue(store.stressSwitchAlone(device.id))
        assertNull(store.stressCalibration(device.id))

        // As Huawei Health does at each connection; another answer then means it is on already.
        aloneAnswer = 107_001
        settings.whileHeld(device, held.linkFor(device.id)!!)
        assertEquals(2, band.sent(0x20, 0x09).size)
        assertEquals(HuaweiStressSwitch.ON, settings.switchStressOn(device.id))
    }

    @Test
    fun `a band that refuses the switch alone wants a calibration, or is switched on from the one kept`() = runTest {
        aloneAnswer = 107_001
        readsMood = false
        val (device, band) = held()

        assertEquals(HuaweiStressSwitch.NEEDS_CALIBRATION, settings.switchStressOn(device.id))
        assertNull(store.choices(device.id).autoStress)

        store.putStressCalibration(device.id, HuaweiStressCalibration(40, List(12) { it.toFloat() }, 1_766_000_000))
        assertEquals(HuaweiStressSwitch.ON, settings.switchStressOn(device.id))

        // The switch alone, refused; then the calibration kept, without the switch alone before it.
        val sent = band.sent(0x20, 0x09).map { it.tlv() }
        assertEquals(listOf(null, 40), sent.map { it.byte(0x02) })
        assertEquals(true, store.choices(device.id).autoStress)
    }

    @Test
    fun `a calibrated band is never sent the switch alone, and one that was is sent its calibration once`() = runTest {
        readsMood = false
        val (device, band) = held()
        assertTrue(calibrator().calibrate(device.id) {} is HuaweiStressOutcome.Calibrated)
        val link = held.linkFor(device.id)!!

        // Its links leave it as it is: the switch alone dropped a Band 9's calibration.
        settings.whileHeld(device, link)
        settings.whileHeld(device, link)
        assertEquals(1, band.sent(0x20, 0x09).size)

        // A band an earlier version sent the switch alone since its calibration: the calibration again, once.
        store.putStressSwitchAlone(device.id)
        settings.whileHeld(device, link)
        settings.whileHeld(device, link)
        val sent = band.sent(0x20, 0x09).map { it.tlv() }
        assertEquals(2, sent.size)
        assertEquals(sent[0].byte(0x02), sent[1].byte(0x02))
        assertEquals(48, sent[1].bytes(0x03)!!.size)
        assertFalse(store.stressSwitchAlone(device.id))
        // Switched on again from the screen: the calibration, not the switch alone.
        assertEquals(HuaweiStressSwitch.ON, settings.switchStressOn(device.id))
        assertEquals(sent[0].byte(0x02), band.sent(0x20, 0x09).last().tlv().byte(0x02))
    }

    @Test
    fun `a band whose beats do not come is not calibrated, its test is stopped and its stress left as it was`() = runTest {
        beats = false
        val (device, band) = held()

        val outcome = calibrator().calibrate(device.id) {}

        assertEquals(HuaweiStressOutcome.Unsteady, outcome)
        assertEquals(listOf(3, 4), band.sent(0x19, 0x01).map { it.tlv().byte(0x01) })
        assertTrue(band.sent(0x20, 0x09).isEmpty())
        assertNull(store.choices(device.id).autoStress)
        assertEquals(HuaweiStressOutcome.Unreachable, calibrator().calibrate("no such band") {})
    }

    private companion object {
        const val NOW_MILLIS = 1_766_150_000_000L

        /** About a minute of beats near 75 a minute, breathing in and out, each with a good signal, in one message. */
        val STEADY_BEATS = huaweiTlv {
            child(0x82) {
                for (index in 0 until 72) {
                    child(0x83) {
                        short(0x04, 800 + (45 * sin(index * 0.55)).roundToInt() + (index * 7) % 11)
                        byte(0x05, 100)
                    }
                }
            }
        }
    }
}
