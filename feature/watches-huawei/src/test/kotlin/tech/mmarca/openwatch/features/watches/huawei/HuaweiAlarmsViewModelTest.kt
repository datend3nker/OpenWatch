package tech.mmarca.openwatch.features.watches.huawei

import android.app.Application
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.devices.huawei.HuaweiAlarm
import tech.mmarca.openwatch.devices.huawei.HuaweiAlarmBook
import tech.mmarca.openwatch.devices.huawei.HuaweiSmartAlarm
import tech.mmarca.openwatch.navigation.HuaweiBandAlarms
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule

/** A band's alarms, read from it, edited on the phone and sent back as a whole. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HuaweiAlarmsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private var book: HuaweiAlarmBook? = HuaweiAlarmBook(
        alarms = listOf(HuaweiAlarm(1, true, 7, 0, DayOfWeek.entries.take(5).toSet(), "Alarm"), HuaweiAlarm(3, false, 9, 30)),
        smart = null,
        readable = true,
        hasSmart = false,
    )
    private val written = mutableListOf<Pair<List<HuaweiAlarm>, HuaweiSmartAlarm?>>()
    private var bandTakes = true

    private fun viewModel() = HuaweiAlarmsViewModel(
        routeHandle(HuaweiBandAlarms("band")),
        mainDispatcherRule.dispatcherProvider,
        readAlarms = { book ?: error("away") },
        writeAlarms = { _, alarms, smart ->
            if (!bandTakes) error("away")
            written += alarms to smart
        },
    )

    @Test
    fun `the band's alarms are shown, a new one takes the first free slot, and a send carries the whole list`() {
        val viewModel = viewModel()
        assertEquals(listOf(1, 3), viewModel.state.value.alarms.map { it.index })
        assertFalse(viewModel.state.value.canSend)

        viewModel.save(null, HuaweiAlarm(0, true, 6, 15))
        viewModel.setEnabled(1, false)
        viewModel.delete(0)
        assertTrue(viewModel.state.value.unsent)
        viewModel.send()

        assertEquals(listOf(2 to false, 3 to false), written.single().first.map { it.index to it.enabled })
        assertNull(written.single().second)
        assertEquals(HuaweiAlarmsSent.SENT, viewModel.state.value.sent)
        assertFalse(viewModel.state.value.unsent)
    }

    @Test
    fun `a band adds alarms up to the slots it keeps`() {
        book = HuaweiAlarmBook((1..9).map { HuaweiAlarm(it, true, 7, 0) }, null, readable = true, hasSmart = false, slots = 10)
        val viewModel = viewModel()
        assertTrue(viewModel.state.value.canAdd)

        viewModel.save(null, HuaweiAlarm(0, true, 6, 15))
        assertEquals(10, viewModel.state.value.alarms.last().index)
        assertFalse(viewModel.state.value.canAdd)
    }

    @Test
    fun `a band out of reach says so on reading and on sending, and keeps the edits`() {
        book = null
        val unread = viewModel()
        assertTrue(unread.state.value.readFailed)
        assertFalse(unread.state.value.canAdd)

        book = HuaweiAlarmBook(emptyList(), null, readable = false, hasSmart = true)
        bandTakes = false
        val viewModel = viewModel()
        viewModel.saveSmart(HuaweiSmartAlarm(true, 6, 30, windowMinutes = 20))
        viewModel.send()

        assertEquals(HuaweiAlarmsSent.FAILED, viewModel.state.value.sent)
        assertTrue(viewModel.state.value.unsent)
        assertEquals(20, viewModel.state.value.smart?.windowMinutes)
    }
}
