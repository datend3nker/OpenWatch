package tech.mmarca.openwatch.devices.huawei

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.preferences.BiologicalSex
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

/** A band's settings: what follows the app on every link, the wearer's choices once after pairing and when changed. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiSettingsServiceTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio().apply {
        // A band that takes each setting with "done".
        val settings = listOf(0x01 to 0x04, 0x0C to 0x01, 0x0B to 0x03) + listOf(0x01, 0x02, 0x07, 0x16, 0x17, 0x1D, 0x22, 0x24, 0x25).map { 0x07 to it }
        configure = { band -> for (setting in settings) band.commands[setting] = { huaweiTlv { int(0x7F, 0x186A0) } } }
    }
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val profile = object : BodyProfileRepository {
        override fun declared() = BodyProfile(birthYear = 1990, weightKg = 70.0, heightCm = 172.0, sex = BiologicalSex.MALE)
        override suspend fun resolve() = declared()
    }
    private val goals = object : SharedGoals {
        override fun current(): Map<DailyGoal, Int?> = mapOf(DailyGoal.STEPS to 9000)
        override fun set(goal: DailyGoal, value: Int?) = Unit
    }
    private val service = HuaweiSettingsService(
        store, held, profile, goals,
        object : HuaweiPhonePreferences { override val imperialUnits = false },
        { HuaweiPhoneFormats("es-ES", hours24 = true, dateOrder = HuaweiDateOrder.DAY_FIRST) },
        { LocalDate.of(2026, 12, 18) },
    )

    /** Pairs a band and holds its link with the service answering it, and returns it with the simulated band of the held link. */
    private suspend fun TestScope.held(): Pair<BleSensorDevice, FakeHuaweiBand> {
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val band = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(band, "Band") as HuaweiOnboardOutcome.Succeeded).device
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(service))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return device to radio.sessions.last().first
    }

    private fun FakeHuaweiBand.sent(serviceId: Int, commandId: Int) = received.filter { it.isOf(serviceId, commandId) }

    @Test
    fun `a held band is told the body, the goal, the language and formats, and the choices once`() = runTest {
        val (device, band) = held()

        val info = band.sent(0x07, 0x02).single().tlv()
        assertEquals(listOf(172, 70, 36, 1), listOf(0x01, 0x02, 0x03, 0x05).map { info.byte(it) })
        assertEquals(9000, band.sent(0x07, 0x01).single().tlv().child(0x81)!!.child(0x82)!!.int(0x05))
        assertEquals("es-ES", band.sent(0x0C, 0x01).single().tlv().string(0x01))
        assertEquals(3, band.sent(0x01, 0x04).single().tlv().child(0x81)!!.byte(0x02))
        assertEquals(1, band.sent(0x07, 0x17).single().tlv().byte(0x01))
        assertTrue(band.sent(0x01, 0x09).isEmpty())
        assertTrue(store.choicesSent(device.id))
    }

    @Test
    fun `a choice is sent over the held link at once, and kept for the next link when none is held`() = runTest {
        val (device, band) = held()
        val choices = HuaweiChoices(
            autoSpo2 = false,
            lowSpo2Alert = 90,
            activityReminder = HuaweiActivityReminder(60, LocalTime.of(9, 0), LocalTime.of(17, 0), setOf(DayOfWeek.MONDAY)),
        )

        assertTrue(service.save(device.id, choices))
        assertEquals(0, band.sent(0x07, 0x24).last().tlv().byte(0x01))
        assertEquals(90, band.sent(0x07, 0x25).last().tlv().byte(0x02))
        assertEquals(choices, store.choices(device.id))

        assertFalse(service.save("other", choices))
        assertFalse(store.choicesSent("other"))
        assertTrue(0x24 in service.takes(device.id) && 0x09 !in service.takes(device.id))
    }

    @Test
    fun `a setting the band does not list is offered and sent once the wearer asks for it, and no longer when they stop`() = runTest {
        val (device, band) = held()
        // A band that lists automatic heart rate but not automatic blood oxygen.
        store.putCapabilities(device.id, HuaweiCapabilities(mapOf(0x07 to setOf(0x01, 0x02, 0x17)), ByteArray(32), 0), "1.0")
        assertEquals(setOf(HuaweiBandSettings.AUTO_SPO2), service.forcible(device.id))
        val before = band.sent(0x07, 0x24).size
        service.save(device.id, HuaweiChoices(autoSpo2 = true))
        assertEquals(before, band.sent(0x07, 0x24).size)

        service.setForced(device.id, HuaweiBandSettings.AUTO_SPO2, true)
        assertTrue(HuaweiBandSettings.AUTO_SPO2 in service.takes(device.id))
        service.save(device.id, HuaweiChoices(autoSpo2 = false))
        assertEquals(before + 1, band.sent(0x07, 0x24).size)
        assertEquals(0, band.sent(0x07, 0x24).last().tlv().byte(0x01))
        // What the band listed is kept apart from what the wearer added.
        assertFalse(store.listedCapabilities(device.id).supports(0x07, 0x24))

        service.setForced(device.id, HuaweiBandSettings.AUTO_SPO2, false)
        assertTrue(HuaweiBandSettings.AUTO_SPO2 !in service.takes(device.id))
        assertEquals(emptySet<Int>(), service.forced(device.id))
    }

    @Test
    fun `a Huawei ID named after pairing is kept, and the held link let go so the next session tells the band`() = runTest {
        val (device, _) = held()
        val link = held.linkFor(device.id)!!
        val retired = async { held.awaitRetired(device.id, link) }

        assertTrue(service.saveAccount(device.id, "12345678901234567"))
        runCurrent()

        assertEquals("12345678901234567", service.account(device.id))
        assertTrue(retired.isCompleted)

        // The next session's setup names it to the band.
        held.remove(device.id, link)
        sessions.open(device, "test") {}
        assertEquals("12345678901234567", radio.sessions.last().first.sent(0x1A, 0x05).single().tlv().string(0x01))

        // None again; a band with no link held hears at its next one.
        assertFalse(service.saveAccount(device.id, null))
        assertEquals(null, service.account(device.id))
    }

    @Test
    fun `a band that switches account after its wearer agreed has its link let go, to be dialled again`() = runTest {
        val (device, band) = held()
        val retired = async { held.awaitRetired(device.id, held.linkFor(device.id)!!) }
        runCurrent()
        assertFalse(retired.isCompleted)

        band.push(HuaweiBandSetup.ACCOUNT, HuaweiBandSetup.SWITCH_ACCOUNT, huaweiTlv { byte(0x01, 0) })
        runCurrent()

        assertTrue(retired.isCompleted)
    }

    @Test
    fun `choices survive the store, each unreadable one at its default`() {
        val choices = HuaweiChoices(highHeartRateAlert = 130, activityReminder = HuaweiActivityReminder(30, LocalTime.of(8, 0), LocalTime.of(20, 0), DayOfWeek.entries.toSet()))

        assertEquals(choices, HuaweiChoices.decode(choices.encode()))
        assertEquals(HuaweiChoices(), HuaweiChoices.decode("hr=x;sitting=1,2;unknown=3"))
        assertEquals(HuaweiChoices(), HuaweiChoices.decode(null))
    }
}
