package tech.mmarca.openwatch.features.watches.wearos

import android.app.Application
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.data.repository.contract.PulseWaveWindowSource
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.wearos.calibration.BpCalibrationPairs
import tech.mmarca.openwatch.devices.wearos.calibration.ManualCuffProblem
import tech.mmarca.openwatch.devices.wearos.calibration.ManualCuffReadings
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** Synthetic readings and windows only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ManualCuffViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val zone = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 21, 10, 30, 0, 0, zone).toInstant().toEpochMilli()
    private val minute = 60_000L
    private var windows = emptyList<WearLinkPulseWave>()
    private val readings = ManualCuffReadings(FakeSharedPreferences(), { now })
    private val source = PulseWaveWindowSource { _, since -> windows.filter { it.epochMillis >= since } }
    private val calibration = BpCalibrationPairs(
        cuffs = setOf(readings),
        windows = source,
        state = FakeDeviceStateRepository(),
        clock = { now },
    )

    private fun window(start: Long, beats: Int = 24, motion1000: Int = 42) = WearLinkPulseWave(start, beats, 26, 87, 812, 1960, 3400, -640, -310, motion1000, false)

    private fun viewModel() = ManualCuffViewModel(
        savedStateHandle = routeHandle(DeviceDetail("w")),
        readings = readings,
        calibration = calibration,
        windows = source,
        dispatchers = mainDispatcherRule.dispatcherProvider,
        clock = { now },
        watchIds = { listOf("w", "w2") },
        zone = { zone },
    )

    private fun ManualCuffViewModel.fill(sys: String = "125", dia: String = "80", pulse: String = "") {
        setSystolic(sys)
        setDiastolic(dia)
        setPulse(pulse)
    }

    @Test
    fun `the dialog opens at now and is closed again by dismissing it`() = runTest {
        val vm = viewModel()
        assertNull(vm.uiState.value.dialog)
        vm.openDialog()
        assertEquals(now, vm.uiState.value.dialog?.atMillis)
        vm.dismissDialog()
        assertNull(vm.uiState.value.dialog)
    }

    @Test
    fun `typed text keeps only digits`() = runTest {
        val vm = viewModel()
        vm.openDialog()
        vm.setSystolic("1x2,5")
        assertEquals("125", vm.uiState.value.dialog?.systolic)
    }

    @Test
    fun `a valid entry is kept, closes the dialog and counts the card up`() = runTest {
        val vm = viewModel()
        vm.openDialog()
        vm.fill()
        vm.setTime(10, 10)
        vm.save()
        val state = vm.uiState.value
        assertNull(state.dialog)
        assertEquals(1, state.version)
        assertEquals(125, state.entries.single().reading.systolicMmHg)
        assertEquals(now - 20 * minute, state.entries.single().reading.atMillis)
    }

    @Test
    fun `a refused entry keeps the dialog open with the reason, and keeps nothing`() = runTest {
        val vm = viewModel()
        vm.openDialog()
        vm.fill(sys = "300")
        vm.save()
        assertEquals(ManualCuffProblem.SYSTOLIC_RANGE, vm.uiState.value.dialog?.problem)
        assertTrue(readings.all().isEmpty())
        vm.setSystolic("120")
        assertNull(vm.uiState.value.dialog?.problem)
    }

    @Test
    fun `a time later today than now is refused as the future`() = runTest {
        val vm = viewModel()
        vm.openDialog()
        vm.fill()
        vm.setTime(11, 0)
        vm.save()
        assertEquals(ManualCuffProblem.FUTURE, vm.uiState.value.dialog?.problem)
    }

    @Test
    fun `an entry within a minute of a kept one says it replaces it`() = runTest {
        val vm = viewModel()
        vm.openDialog()
        vm.fill()
        vm.save()
        vm.openDialog()
        assertTrue(vm.uiState.value.dialog?.replacesEarlier == true)
        vm.setTime(10, 0)
        assertFalse(vm.uiState.value.dialog?.replacesEarlier == true)
    }

    @Test
    fun `an entry is paired with a window beside it, and one with none is shown unpaired`() = runTest {
        windows = listOf(window(now - 3 * minute))
        val vm = viewModel()
        vm.openDialog()
        vm.fill()
        vm.save()
        vm.openDialog()
        vm.fill(sys = "130")
        vm.setTime(8, 0)
        vm.save()
        val byTime = vm.uiState.value.entries
        assertEquals(listOf(false, true), byTime.map { it.paired })
    }

    @Test
    fun `an entry whose window has too few beats or too much motion is not shown as paired`() = runTest {
        windows = listOf(window(now - 3 * minute, beats = 5))
        val vm = viewModel()
        vm.openDialog()
        vm.fill()
        vm.save()
        assertEquals(listOf(false), vm.uiState.value.entries.map { it.paired })
        windows = listOf(window(now - 3 * minute, motion1000 = 900))
        val moving = viewModel()
        moving.openDialog()
        moving.fill()
        moving.save()
        assertEquals(listOf(false), moving.uiState.value.entries.map { it.paired })
    }

    @Test
    fun `deleting a reading removes it and its pair`() = runTest {
        windows = listOf(window(now - 3 * minute))
        val vm = viewModel()
        vm.openDialog()
        vm.fill()
        vm.save()
        assertEquals(1, calibration.pairs("w").size)
        vm.delete(now)
        assertTrue(vm.uiState.value.entries.isEmpty())
        assertTrue(calibration.pairs("w").isEmpty())
        assertEquals(2, vm.uiState.value.version)
    }

    @Test
    fun `the newest window's confidence shows, and the pair shows its window and gap`() = runTest {
        windows = listOf(window(now - 20 * minute), window(now - 3 * minute))
        val vm = viewModel()
        vm.load()
        assertEquals(87, vm.uiState.value.latestWindowPercent)
        assertTrue(vm.uiState.value.latestWindowGood)
        vm.openDialog()
        vm.fill()
        vm.save()
        val entry = vm.uiState.value.entries.single()
        assertEquals(87, entry.windowPercent)
        assertEquals(3L, entry.gapMinutes)
    }

    @Test
    fun `a low window is shown as not good`() = runTest {
        windows = listOf(WearLinkPulseWave(now - minute, 24, 26, 30, 812, 1960, 3400, -640, -310, 42, true))
        val vm = viewModel()
        vm.load()
        assertEquals(30, vm.uiState.value.latestWindowPercent)
        assertFalse(vm.uiState.value.latestWindowGood)
    }

    @Test
    fun `a reading replaced within a minute loses the pair made with its old values`() = runTest {
        windows = listOf(window(now - 3 * minute))
        val vm = viewModel()
        vm.openDialog()
        vm.fill(sys = "120", dia = "80")
        vm.save()
        assertEquals(120, calibration.pairs("w").single().pair.cuff.systolicMmHg)
        vm.openDialog()
        vm.fill(sys = "135", dia = "85")
        vm.save()
        assertEquals(135, calibration.pairs("w").single().pair.cuff.systolicMmHg)
    }

    @Test
    fun `deleting a reading removes the pair made for another watch too`() = runTest {
        windows = listOf(window(now - 3 * minute))
        val vm = viewModel()
        vm.openDialog()
        vm.fill()
        vm.save()
        calibration.refresh("w2")
        assertEquals(1, calibration.pairs("w2").size)
        vm.delete(now)
        assertTrue(calibration.pairs("w2").isEmpty())
    }
}
