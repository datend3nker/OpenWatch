package tech.mmarca.openwatch.features.watches.huawei

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.devices.huawei.HuaweiBandSettings
import tech.mmarca.openwatch.devices.huawei.HuaweiChoices
import tech.mmarca.openwatch.devices.huawei.HuaweiStressOutcome
import tech.mmarca.openwatch.devices.huawei.HuaweiStressSwitch
import tech.mmarca.openwatch.navigation.HuaweiSettings
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule

/** A band's own settings: each change kept and sent, or kept for the band's next link. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HuaweiSettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val saved = mutableListOf<HuaweiChoices>()
    private var held = true
    private var account: String? = "12345678901234567"
    private var calibrated = false
    private var outcome: HuaweiStressOutcome = HuaweiStressOutcome.Calibrated(score = 42, level = 2)

    private fun viewModel() = HuaweiSettingsViewModel(
        routeHandle(HuaweiSettings("band")),
        mainDispatcherRule.dispatcherProvider,
        read = { HuaweiChoices(lowSpo2Alert = 90) },
        takes = { setOf(HuaweiBandSettings.AUTO_SPO2, HuaweiBandSettings.LOW_SPO2_ALERT) + forced },
        save = { _, choices ->
            saved += choices
            held
        },
        readAccount = { account },
        saveAccount = { _, value ->
            account = value
            held
        },
        stress = HuaweiStressSetting(
            takes = { true },
            calibrated = { calibrated },
            calibrate = { _, onSecondsLeft ->
                onSecondsLeft(60)
                onSecondsLeft(0)
                outcome
            },
            switchOn = { switchOn },
        ),
        forcing = HuaweiForcing(
            forcible = { setOf(HuaweiBandSettings.AUTO_HEART_RATE) },
            forced = { forced },
            set = { _, command, on -> forced = if (on) forced + command else forced - command },
        ),
        quickReplies = HuaweiQuickReplySetting(
            takes = { true },
            text = { replies.ifEmpty { "OK\nYes" } },
            save = { _, text ->
                replies = text.lines().filter(String::isNotBlank).joinToString("\n")
                held
            },
        ),
    )

    /** The quick replies kept for the band, one a line; empty for the default ones. */
    private var replies = ""

    /** The settings the band does not list that the wearer has offered anyway. */
    private var forced = setOf<Int>()

    /** How the band takes the switch alone: by default it wants a first measurement. */
    private var switchOn = HuaweiStressSwitch.NEEDS_CALIBRATION

    @Test
    fun `a change is saved with every other choice, and says where it went`() {
        val viewModel = viewModel()
        assertEquals(90, viewModel.state.value.choices.lowSpo2Alert)

        viewModel.update { it.copy(autoSpo2 = false) }
        assertEquals(HuaweiChoices(autoSpo2 = false, lowSpo2Alert = 90), saved.single())
        assertEquals(HuaweiSettingsSaved.SENT, viewModel.state.value.saved)

        held = false
        viewModel.update { it.copy(lowSpo2Alert = null) }
        assertFalse(viewModel.state.value.choices.autoSpo2)
        assertEquals(HuaweiSettingsSaved.KEPT, viewModel.state.value.saved)
    }

    @Test
    fun `the Huawei ID is shown, takes digits only, and is kept when saved, none for an empty field`() {
        val viewModel = viewModel()
        assertEquals("12345678901234567", viewModel.state.value.accountInput)
        assertFalse(viewModel.state.value.accountChanged)

        viewModel.updateAccountInput("98 76-abc5432109876543210999")
        assertEquals("98765432109876543210", viewModel.state.value.accountInput)
        assertTrue(viewModel.state.value.accountChanged)

        // The band asks to erase its data once told: the wearer is asked first, and a cancel sends nothing.
        viewModel.saveAccount()
        assertTrue(viewModel.state.value.confirmingAccount)
        assertEquals("12345678901234567", account)
        viewModel.cancelAccount()
        assertFalse(viewModel.state.value.confirmingAccount)
        assertEquals("12345678901234567", account)

        viewModel.saveAccount()
        viewModel.confirmAccount()
        assertEquals("98765432109876543210", account)
        assertEquals(HuaweiSettingsSaved.SENT, viewModel.state.value.accountSaved)
        assertFalse(viewModel.state.value.accountChanged)
        assertFalse(viewModel.state.value.confirmingAccount)

        held = false
        viewModel.updateAccountInput("")
        viewModel.saveAccount()
        viewModel.confirmAccount()
        assertNull(account)
        assertEquals(HuaweiSettingsSaved.KEPT, viewModel.state.value.accountSaved)
    }

    @Test
    fun `stress switched on with no calibration kept goes as the switch alone, where the band takes it`() {
        switchOn = HuaweiStressSwitch.ON
        val viewModel = viewModel()

        viewModel.setStress(true)

        assertNull(viewModel.state.value.calibration)
        assertEquals(true, viewModel.state.value.choices.autoStress)
        assertEquals(HuaweiSettingsSaved.SENT, viewModel.state.value.saved)
    }

    @Test
    fun `stress switched on, on a band that wants a first measurement, opens the calibration, which switches it on when it ends well`() {
        val viewModel = viewModel()
        assertTrue(viewModel.state.value.takesStress)

        viewModel.setStress(true)
        assertEquals(HuaweiStressCalibrationUi.Intro, viewModel.state.value.calibration)
        // Not on yet, and nothing saved: the band is told by the calibration itself.
        assertNull(viewModel.state.value.choices.autoStress)
        assertTrue(saved.isEmpty())

        viewModel.startCalibration()
        assertEquals(HuaweiStressCalibrationUi.Done(42, 2, kept = false), viewModel.state.value.calibration)
        assertEquals(true, viewModel.state.value.choices.autoStress)
        assertTrue(viewModel.state.value.stressCalibrated)

        viewModel.closeCalibration()
        assertNull(viewModel.state.value.calibration)

        // Off is a plain choice, and on again goes from the calibration kept.
        viewModel.setStress(false)
        viewModel.setStress(true)
        assertEquals(listOf(false, true), saved.map { it.autoStress })
        assertNull(viewModel.state.value.calibration)
    }

    @Test
    fun `a calibration that fails says why and leaves stress as it was`() {
        val viewModel = viewModel()
        outcome = HuaweiStressOutcome.Unsteady

        viewModel.openCalibration()
        viewModel.startCalibration()
        assertEquals(HuaweiStressCalibrationUi.Failed(unsteady = true), viewModel.state.value.calibration)

        outcome = HuaweiStressOutcome.Unreachable
        viewModel.startCalibration()
        assertEquals(HuaweiStressCalibrationUi.Failed(unsteady = false), viewModel.state.value.calibration)
        assertNull(viewModel.state.value.choices.autoStress)

        // Measured, but the band's link dropped before it was told: on, and kept for its next link.
        outcome = HuaweiStressOutcome.Kept(score = 61, level = 3)
        viewModel.startCalibration()
        assertEquals(HuaweiStressCalibrationUi.Done(61, 3, kept = true), viewModel.state.value.calibration)
        assertEquals(true, viewModel.state.value.choices.autoStress)
    }

    @Test
    fun `a setting the band does not list is offered at the wearer's word, and shows with the others`() {
        val viewModel = viewModel()
        assertEquals(setOf(HuaweiBandSettings.AUTO_HEART_RATE), viewModel.state.value.forcible)
        assertTrue(HuaweiBandSettings.AUTO_HEART_RATE !in viewModel.state.value.takes)

        viewModel.setForced(HuaweiBandSettings.AUTO_HEART_RATE, true)
        assertTrue(HuaweiBandSettings.AUTO_HEART_RATE in viewModel.state.value.takes)
        assertEquals(setOf(HuaweiBandSettings.AUTO_HEART_RATE), viewModel.state.value.forced)

        viewModel.setForced(HuaweiBandSettings.AUTO_HEART_RATE, false)
        assertTrue(HuaweiBandSettings.AUTO_HEART_RATE !in viewModel.state.value.takes)
    }

    @Test
    fun `quick replies show the kept list, save what the field holds, and an empty field brings the default ones back`() {
        val viewModel = viewModel()
        assertTrue(viewModel.state.value.takesQuickReplies)
        assertEquals("OK\nYes", viewModel.state.value.quickRepliesInput)
        assertFalse(viewModel.state.value.quickRepliesChanged)

        viewModel.updateQuickRepliesInput("Running late\n\nCall you soon")
        assertTrue(viewModel.state.value.quickRepliesChanged)
        viewModel.saveQuickReplies()
        assertEquals("Running late\nCall you soon", viewModel.state.value.quickReplies)
        assertEquals(viewModel.state.value.quickReplies, viewModel.state.value.quickRepliesInput)
        assertEquals(HuaweiSettingsSaved.SENT, viewModel.state.value.quickRepliesSaved)

        held = false
        viewModel.updateQuickRepliesInput("")
        assertNull(viewModel.state.value.quickRepliesSaved)
        viewModel.saveQuickReplies()
        assertEquals("OK\nYes", viewModel.state.value.quickRepliesInput)
        assertEquals(HuaweiSettingsSaved.KEPT, viewModel.state.value.quickRepliesSaved)
    }
}
