package tech.mmarca.openwatch.features.watches.huawei

import android.app.Application
import android.net.Uri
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
import tech.mmarca.openwatch.devices.huawei.HuaweiEphemerisHeld
import tech.mmarca.openwatch.devices.huawei.HuaweiEphemerisImport
import tech.mmarca.openwatch.devices.huawei.HuaweiStore
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule

/** The panel's satellite data section: shown once the watch asked, switched on, a package imported. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HuaweiEphemerisViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private var held: HuaweiEphemerisHeld? = null

    private val log = listOf(
        "2026-12-22 18:00:00.000 in: 1f/01 (9) unasked",
        "2026-12-22 18:00:00.001 aGPS: the watch asks, operation 1 [81{02:1,03:4}]",
        "2026-12-22 18:00:00.002 sync: steps 120 entries",
        "2026-12-22 18:00:00.003 out: 1c/05 (257)",
        "2026-12-22 18:00:00.004 out: 01/0f (12)",
    )

    private fun viewModel() = HuaweiEphemerisViewModel(
        routeHandle(DeviceDetail("watch")),
        mainDispatcherRule.dispatcherProvider,
        store,
        HuaweiEphemerisPackages(
            import = {
                held = HuaweiEphemerisHeld(1_766_400_000_000, listOf("higeo/v1/gnssinfo?type=0x0004/HW_AGNSS"))
                HuaweiEphemerisImport.IMPORTED
            },
            held = { held },
        ),
        logLines = { log },
    )

    @Test
    fun `its details are the satellite data's lines of the log, the relay's own and each message of its services`() {
        val viewModel = viewModel()

        viewModel.showDetails()
        assertEquals(listOf(log[0], log[1], log[3]), viewModel.details.value)
        viewModel.dismissDetails()
        assertNull(viewModel.details.value)
    }

    @Test
    fun `nothing shows until the watch asks, then what it asked for, the switch and the package`() {
        val viewModel = viewModel()
        assertNull(viewModel.state.value.askedAt)

        store.putEphemerisAsked("watch", 1_766_400_100_000, "higeo/v1/gnssinfo?type=0x0004/HW_AGNSS v3")
        viewModel.refresh()
        assertEquals("higeo/v1/gnssinfo?type=0x0004/HW_AGNSS v3", viewModel.state.value.wanted)
        assertFalse(viewModel.state.value.on)

        viewModel.setOn(true)
        assertTrue(store.sendsEphemeris("watch"))
        viewModel.import(Uri.parse("content://files/ephemeris.zip"))
        assertEquals(HuaweiEphemerisImport.IMPORTED, viewModel.state.value.imported)
        assertEquals(1_766_400_000_000, viewModel.state.value.held!!.madeAtMillis)
    }
}
