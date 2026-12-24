package tech.mmarca.openwatch.features.watches.huawei

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.devices.huawei.HuaweiRouteSend
import tech.mmarca.openwatch.devices.huawei.HuaweiUnreachableException
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule

/** A picked GPX file sent to the watch, and what the panel says of it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HuaweiRouteViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private var file: String? = "<gpx/>"
    private val sent = mutableListOf<Pair<String, String>>()
    private var outcome: () -> HuaweiRouteSend = { HuaweiRouteSend.SENT }

    private fun viewModel(available: Boolean = true) = HuaweiRouteViewModel(
        routeHandle(DeviceDetail("band")),
        mainDispatcherRule.dispatcherProvider,
        available = { available },
        send = { _, gpx, name ->
            sent += gpx to name
            outcome()
        },
        readText = { file },
        defaultName = "Route",
    )

    @Test
    fun `a file read is sent with the default name to fall back on, and the outcome shown`() {
        val viewModel = viewModel()
        assertTrue(viewModel.state.value.available)

        viewModel.send(Uri.parse("content://files/walk.gpx"))

        assertEquals(listOf("<gpx/>" to "Route"), sent)
        assertEquals(HuaweiRouteSend.SENT, viewModel.state.value.sent)
        assertFalse(viewModel.state.value.sending)
    }

    @Test
    fun `an unreadable file is no route, and a watch out of reach says so`() {
        val viewModel = viewModel()
        file = null
        viewModel.send(Uri.parse("content://files/x"))
        assertEquals(HuaweiRouteSend.NOT_A_ROUTE, viewModel.state.value.sent)
        assertTrue(sent.isEmpty())

        file = "<gpx/>"
        outcome = { throw HuaweiUnreachableException("out of reach") }
        viewModel.send(Uri.parse("content://files/walk.gpx"))
        assertTrue(viewModel.state.value.unreachable)
        assertEquals(null, viewModel.state.value.sent)
    }
}
