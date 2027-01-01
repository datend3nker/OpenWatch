package tech.mmarca.openwatch.wear.features.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wear.MeasurementSource
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.WearSettings
import tech.mmarca.openwatch.wear.sources.SourceChoice
import tech.mmarca.openwatch.wear.sources.SourceChoices
import tech.mmarca.openwatch.wearlink.HeartRateInterval

/** The recording settings' ViewModel: a setting the phone changes shows at once, and every change goes to the port. */
class RecordingSettingsViewModelTest {

    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val refused = MutableStateFlow(false)

    /** A vendor that offers a second source for the heart rate and two more for the HRV, the last behind a grant. */
    private val choices = SourceChoices(
        heartRate = listOf(SourceChoice(MeasurementSource.RAW_SENSOR, 1), SourceChoice(MeasurementSource.SAMSUNG_PLATFORM, 2)),
        hrv = listOf(
            SourceChoice(MeasurementSource.RAW_SENSOR, 3),
            SourceChoice(MeasurementSource.SAMSUNG_PLATFORM, 4),
            SourceChoice(MeasurementSource.SAMSUNG_PPG, 5, permission = "a.grant"),
        ),
        note = NOTE,
        refused = refused,
        refusedNote = REFUSED_NOTE,
    )
    private val port = FakePort(choices)
    private val settings = MutableStateFlow(SETTINGS)

    @After
    fun tearDown() = scope.cancel()

    private fun viewModel(port: RecordingSettingsPort = this.port) = RecordingSettingsViewModel(port, settings, Dispatchers.Unconfined, scope).also { vm ->
        // The screen collects the state while it is shown; so does the test.
        scope.launch { vm.state.collect {} }
    }

    @Test
    fun `a setting the phone changes shows at once, with the vendor's sources where the watch has them`() {
        val vm = viewModel()
        assertEquals(HeartRateInterval.EVERY_10_SECONDS, vm.state.value.settings?.heartRateDay)
        assertEquals(choices.heartRate, vm.state.value.heartRateChoices)
        assertEquals(choices.hrv, vm.state.value.hrvChoices)
        assertEquals(NOTE, vm.state.value.sourcesNote)

        // What SET_PREF ends in: the stored settings change, and the flow follows.
        settings.value = SETTINGS.copy(heartRateDay = HeartRateInterval.POWER_SAVE)

        assertEquals(HeartRateInterval.POWER_SAVE, vm.state.value.settings?.heartRateDay)
    }

    @Test
    fun `the skin row shows on a watch with only a skin sensor, and no source is offered to choose`() {
        val vm = viewModel(FakePort(choices = null, skin = true, spo2 = false))

        assertTrue(vm.state.value.skin)
        assertFalse(vm.state.value.spo2)
        assertTrue(vm.state.value.heartRateChoices.isEmpty() && vm.state.value.hrvChoices.isEmpty())
        assertNull(vm.state.value.sourcesNote)
    }

    @Test
    fun `skin temperature and SpO2 each come off the port, not off the sources offered`() {
        // The port answers them apart; the screen shows each exactly as the port says.
        val vm = viewModel(FakePort(choices, skin = false, spo2 = true))

        assertFalse(vm.state.value.skin)
        assertTrue(vm.state.value.spo2)
        assertEquals(choices.hrv, vm.state.value.hrvChoices)
    }

    @Test
    fun `the motion recording is offered only where the port says its files can be read`() {
        assertFalse(viewModel(FakePort(choices, rawMotion = false)).state.value.rawMotion)
        assertTrue(viewModel(FakePort(choices, rawMotion = true)).state.value.rawMotion)
    }

    @Test
    fun `a source's setting steps through its choices and round again`() {
        assertEquals(MeasurementSource.SAMSUNG_PLATFORM, nextChoice(choices.hrv, MeasurementSource.RAW_SENSOR)?.id)
        assertEquals(MeasurementSource.SAMSUNG_PPG, nextChoice(choices.hrv, MeasurementSource.SAMSUNG_PLATFORM)?.id)
        assertEquals(MeasurementSource.RAW_SENSOR, nextChoice(choices.hrv, MeasurementSource.SAMSUNG_PPG)?.id)
        // A stored choice the watch does not offer steps to the first.
        assertEquals(MeasurementSource.RAW_SENSOR, nextChoice(choices.heartRate, MeasurementSource.SAMSUNG_PPG)?.id)
        assertNull(nextChoice(emptyList(), MeasurementSource.RAW_SENSOR))
    }

    @Test
    fun `a button changes the stored settings through the port, from what is stored then`() {
        val vm = viewModel()
        port.stored = SETTINGS.copy(maxHeartRate = 182)

        vm.setHeartRatePowerSave(true)
        vm.setHrvSource(WearSettings.Source.SAMSUNG_PLATFORM)

        assertEquals(
            SETTINGS.copy(
                heartRateDay = HeartRateInterval.POWER_SAVE,
                hrvSource = WearSettings.Source.SAMSUNG_PLATFORM,
                maxHeartRate = 182,
            ),
            port.stored,
        )
    }

    @Test
    fun `the platform's refusal shows at once, and goes once it serves again`() {
        val vm = viewModel()
        assertNull(vm.state.value.refusedNote)

        refused.value = true
        assertEquals(REFUSED_NOTE, vm.state.value.refusedNote)

        refused.value = false
        assertNull(vm.state.value.refusedNote)
    }

    @Test
    fun `auto-pause and workout detection are on until switched off`() {
        val vm = viewModel()
        assertTrue(SETTINGS.autoPause && SETTINGS.autoDetect)

        vm.setAutoPause(false)
        vm.setAutoDetect(false)

        assertEquals(SETTINGS.copy(autoPause = false, autoDetect = false), port.stored)
    }

    @Test
    fun `sweat loss is offered only where the port lists it, and off until switched on`() {
        assertFalse(viewModel().state.value.sweatLoss)
        assertFalse(SETTINGS.sweatLoss)

        val listing = FakePort(choices, sweatLoss = true)
        val vm = viewModel(listing)
        assertTrue(vm.state.value.sweatLoss)
        vm.setSweatLoss(true)

        assertEquals(SETTINGS.copy(sweatLoss = true), listing.stored)
    }

    private class FakePort(
        private val choices: SourceChoices?,
        private val skin: Boolean = true,
        private val spo2: Boolean = true,
        private val sweatLoss: Boolean = false,
        private val rawMotion: Boolean = false,
    ) : RecordingSettingsPort {
        var stored = SETTINGS

        override fun choices(): SourceChoices? = choices

        override fun skin(): Boolean = skin

        override fun spo2(): Boolean = spo2

        override fun sweatLoss(): Boolean = sweatLoss

        override fun rawMotion(): Boolean = rawMotion

        override fun change(change: (WatchPreferences) -> WatchPreferences) {
            stored = change(stored)
        }
    }

    private companion object {
        const val NOTE = 10
        const val REFUSED_NOTE = 11

        val SETTINGS = WatchPreferences(
            heartRateDay = HeartRateInterval.EVERY_10_SECONDS,
            heartRateSource = WearSettings.Source.RAW_SENSOR,
            hrvSource = WearSettings.Source.RAW_SENSOR,
            skinTemperature = false,
            spo2AtNight = false,
        )
    }
}
