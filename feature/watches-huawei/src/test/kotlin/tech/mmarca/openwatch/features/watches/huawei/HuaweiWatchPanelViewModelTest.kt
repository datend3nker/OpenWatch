package tech.mmarca.openwatch.features.watches.huawei

import android.app.Application
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.huawei.Band11
import tech.mmarca.openwatch.devices.huawei.HuaweiBandInfo
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardFailure
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardOutcome
import tech.mmarca.openwatch.devices.huawei.HuaweiOnboardStep
import tech.mmarca.openwatch.devices.huawei.HuaweiStore
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule

/** The Huawei panel says what the band is, as it said at its last session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HuaweiWatchPanelViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())

    /** What the find was told, and its answer: whether the band could be reached. */
    private var stops = mutableListOf<Deferred<Unit>>()
    private var reachable = true

    private var calendarAsked = 0
    private val gpsSwitched = mutableListOf<String>()
    private val asHuaweiSwitched = mutableListOf<String>()

    private fun viewModel() = HuaweiWatchPanelViewModel(
        routeHandle(DeviceDetail("band")),
        store,
        mainDispatcherRule.dispatcherProvider,
        findBand = { _, stop ->
            stops += stop
            if (reachable) stop.await()
            reachable
        },
        calendarSwitchedOn = { calendarAsked++ },
        appVersion = "1.2.3",
        logLines = { logLines },
        pairBandAgain = { band, onStep ->
            onStep(HuaweiOnboardStep.PAIRING)
            pairOutcome(band)
        },
        logMark = { 7 },
        logSince = { mark -> listOf("since $mark: pairing: the band went silent") },
        phoneGpsSwitched = { gpsSwitched += it },
        asHuaweiPhoneSwitched = { asHuaweiSwitched += it },
    )

    /** How pairing the band again ends. */
    private var pairOutcome: (BleSensorDevice) -> HuaweiOnboardOutcome = { HuaweiOnboardOutcome.Failed(HuaweiOnboardFailure.UNREACHABLE) }

    private var logLines = listOf<String>()

    private val device = BleSensorDevice(
        id = "band", displayName = "Band", address = "64:79:24:8A:A3:F7", bluetoothName = null, capabilities = emptySet(),
        enabled = true, wheelCircumferenceMm = null, addedAt = Instant.EPOCH,
    )

    @Test
    fun `the sync details show the log as it stands when asked, until closed`() {
        val viewModel = viewModel()
        assertNull(viewModel.syncDetails.value)
        logLines = listOf("12-19 10:00:00.000 sync start: requested")

        viewModel.showSyncDetails()
        logLines = logLines + "12-19 10:00:01.000 sync done"

        assertEquals(listOf("12-19 10:00:00.000 sync start: requested"), viewModel.syncDetails.value)
        assertEquals("1.2.3", viewModel.appVersion)
        viewModel.dismissSyncDetails()
        assertNull(viewModel.syncDetails.value)
    }

    @Test
    fun `a band that refused its key is paired again in place, and then says so no more`() {
        store.putRefused("band", true)
        val viewModel = viewModel()
        assertTrue(viewModel.band.value.refused)
        // As the pairing does: a new key is one the band has not refused.
        pairOutcome = { band ->
            store.putRefused(band.id, false)
            HuaweiOnboardOutcome.Succeeded(band, associated = true)
        }
        var paired = 0

        viewModel.pairAgain(device) { paired++ }

        assertEquals(1, paired)
        assertFalse(viewModel.band.value.refused)
        assertEquals(HuaweiPairAgainState(), viewModel.pairAgain.value)
    }

    @Test
    fun `a pairing again that does not finish says why, with that try's lines to send`() {
        store.putRefused("band", true)
        val viewModel = viewModel()
        var paired = 0

        viewModel.pairAgain(device) { paired++ }

        val state = viewModel.pairAgain.value
        assertEquals(0, paired)
        assertFalse(state.running)
        assertEquals(R.string.huawei_pair_unreachable, state.failure)
        assertTrue(state.details!!.startsWith("OpenWatch 1.2.3, Android API "))
        assertTrue(state.details!!.endsWith("Huawei pairing details\nsince 7: pairing: the band went silent"))
        assertTrue(viewModel.band.value.refused)
    }

    @Test
    fun `a band never asked shows nothing of itself`() {
        val band = viewModel().band.value

        assertNull(band.model)
        assertNull(band.software)
        assertFalse(band.refused)
    }

    @Test
    fun `the band's short name, its software and its charging, read again on a refresh`() {
        val viewModel = viewModel()
        store.putBandInfo("band", HuaweiBandInfo("Candy-B19FB", "6.0.0.125(SP7C00M02)", hardwareVersion = null, name = "CDY-B19"))
        store.putCharging("band", true)
        store.putRefused("band", true)

        viewModel.refresh()

        val band = viewModel.band.value
        assertEquals("CDY-B19", band.model)
        assertEquals("6.0.0.125(SP7C00M02)", band.software)
        assertEquals(true, band.charging)
        assertTrue(band.refused)
    }

    @Test
    fun `a band that can be found alerts until the same control stops it, and one out of reach says so`() {
        store.putCapabilities("band", Band11.CAPABILITIES, Band11.SOFTWARE)
        val viewModel = viewModel()
        assertTrue(viewModel.band.value.canFind)

        viewModel.toggleFind(device)
        assertTrue(viewModel.find.value.alerting)
        viewModel.toggleFind(device)
        assertTrue((stops.single() as CompletableDeferred).isCompleted)
        assertFalse(viewModel.find.value.alerting)
        assertFalse(viewModel.find.value.failed)

        reachable = false
        viewModel.toggleFind(device)
        assertFalse(viewModel.find.value.alerting)
        assertTrue(viewModel.find.value.failed)
    }

    @Test
    fun `the calendar switch shows where the band has the app, and switched on sends the calendar at once`() {
        store.putCapabilities("band", Band11.CAPABILITIES, Band11.SOFTWARE)
        val viewModel = viewModel()
        assertTrue(viewModel.band.value.hasCalendar)
        assertFalse(viewModel.band.value.calendar)

        viewModel.setCalendar(true)
        assertTrue(store.calendar("band"))
        assertEquals(1, calendarAsked)
        viewModel.setCalendar(false)
        assertFalse(store.calendar("band"))
        assertEquals(1, calendarAsked)
    }

    @Test
    fun `the phone GPS switch is kept and the band told each way`() {
        store.putCapabilities("band", Band11.CAPABILITIES, Band11.SOFTWARE)
        val viewModel = viewModel()
        assertTrue(viewModel.band.value.hasGps)

        viewModel.setPhoneGps(true)
        assertTrue(store.phoneGps("band"))
        viewModel.setPhoneGps(false)
        assertFalse(store.phoneGps("band"))
        assertEquals(listOf("band", "band"), gpsSwitched)
    }

    @Test
    fun `the Huawei phone experiment is off until switched on, kept, and lets the held band go each way`() {
        val viewModel = viewModel()
        assertFalse(viewModel.band.value.asHuaweiPhone)

        viewModel.setAsHuaweiPhone(true)
        assertTrue(store.asHuaweiPhone("band"))
        assertTrue(viewModel.band.value.asHuaweiPhone)
        viewModel.setAsHuaweiPhone(false)
        assertFalse(store.asHuaweiPhone("band"))
        assertEquals(listOf("band", "band"), asHuaweiSwitched)
    }

    @Test
    fun `another app's workout on the band is off until switched on, and kept`() {
        val viewModel = viewModel()
        assertFalse(viewModel.band.value.phoneWorkout)

        viewModel.setPhoneWorkout(true)
        assertTrue(store.showsPhoneWorkout("band"))
        assertTrue(viewModel.band.value.phoneWorkout)
        viewModel.setPhoneWorkout(false)
        assertFalse(store.showsPhoneWorkout("band"))
    }
}
