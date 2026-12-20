package tech.mmarca.openwatch.features.settings

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openwatch.data.repository.OpenWatchPreferences
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.domain.preferences.SharedUnitChoice
import tech.mmarca.openwatch.domain.preferences.SystemUnitSystemProvider
import tech.mmarca.openwatch.domain.preferences.UnitSystem
import tech.mmarca.openwatch.domain.preferences.UnitSystemPreference
import tech.mmarca.openwatch.features.watches.WatchNotificationsGateway
import tech.mmarca.openwatch.link.LinkElevationTiles
import tech.mmarca.openwatch.link.SharedElevationStatus
import tech.mmarca.openwatch.util.MainDispatcherRule

/** Settings shows what is stored and what Android granted, and writes the switches through. */
class SettingsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val preferences = OpenWatchPreferences(FakeSharedPreferences(), SystemUnitSystemProvider { UnitSystem.METRIC })
    private var accessGranted = false
    private val notifications = mockk<WatchNotificationsGateway> { every { isNotificationAccessGranted() } answers { accessGranted } }
    private val elevationStatus = MutableStateFlow(SharedElevationStatus())
    private val elevation = mockk<LinkElevationTiles> { every { status } returns elevationStatus }

    @Test
    fun `a refresh reads the switches and whether notification access was granted`() {
        val vm = SettingsViewModel(preferences, notifications, elevation, versionName = "0.4.1")
        preferences.healthConnectSyncEnabled = false
        accessGranted = true

        vm.refresh()

        assertFalse(vm.uiState.value.syncEnabled)
        assertTrue(vm.uiState.value.notificationAccessGranted)
    }

    @Test
    fun `the elevation tiles a connected app handed over show on a return to the screen`() {
        val vm = SettingsViewModel(preferences, notifications, elevation, versionName = "0.4.1")
        assertEquals(0, vm.uiState.value.elevationTiles)

        elevationStatus.value = SharedElevationStatus(tileCount = 3, fromApp = "OpenVitals")
        vm.refresh()

        assertEquals(3, vm.uiState.value.elevationTiles)
        assertEquals("OpenVitals", vm.uiState.value.elevationTilesFrom)
    }

    @Test
    fun `the nap switches are stored, the recording is off by default and the debug rows follow the build`() {
        assertFalse(preferences.recordNapCandidates)
        assertTrue(preferences.autoConfirmUnambiguousNaps)
        val release = SettingsViewModel(preferences, notifications, elevation, versionName = "0.4.1")
        assertFalse(release.uiState.value.debugRows)
        val vm = SettingsViewModel(preferences, notifications, elevation, versionName = "0.4.1", debuggable = true)
        assertTrue(vm.uiState.value.debugRows)

        vm.setRecordNapCandidates(true)
        vm.setAutoConfirmNaps(false)

        assertTrue(preferences.recordNapCandidates)
        assertTrue(vm.uiState.value.recordNapCandidates)
        assertFalse(preferences.autoConfirmUnambiguousNaps)
        assertFalse(vm.uiState.value.autoConfirmNaps)
    }

    @Test
    fun `a debuggable build starts with the skip of the question off`() {
        val debug = OpenWatchPreferences(FakeSharedPreferences(), SystemUnitSystemProvider { UnitSystem.METRIC }, autoConfirmNapsDefault = false)
        assertFalse(debug.autoConfirmUnambiguousNaps)
    }

    @Test
    fun `the switches are stored`() {
        val vm = SettingsViewModel(preferences, notifications, elevation, versionName = "0.4.1")

        vm.setSyncEnabled(false)
        vm.setWriteRespiratoryRate(false)
        vm.setWriteSleepBesideOthers(false)

        assertFalse(preferences.healthConnectSyncEnabled)
        assertFalse(preferences.writeRespiratoryRate)
        assertFalse(vm.uiState.value.writeRespiratoryRate)
        assertFalse(preferences.writeSleepBesideOthers)
        assertFalse(vm.uiState.value.writeSleepBesideOthers)
    }

    @Test
    fun `the breathing rate and the night beside other apps' are written until switched off`() {
        val vm = SettingsViewModel(preferences, notifications, elevation, versionName = "0.4.1")

        assertTrue(vm.uiState.value.writeRespiratoryRate)
        assertTrue(vm.uiState.value.writeSleepBesideOthers)
    }

    @Test
    fun `OpenWatch's own units are the region's until one is picked, and a pick is kept`() {
        val vm = SettingsViewModel(preferences, notifications, elevation, versionName = "0.4.1")
        assertEquals(UnitSystemPreference.SYSTEM, vm.uiState.value.unitSystemPreference)
        assertEquals(UnitSystem.METRIC, vm.uiState.value.unitSystem)

        vm.setUnitSystemPreference(UnitSystemPreference.IMPERIAL)

        assertEquals(UnitSystemPreference.IMPERIAL, vm.uiState.value.unitSystemPreference)
        assertEquals(UnitSystem.IMPERIAL, preferences.unitSystem)
        assertNull(vm.uiState.value.unitsDecidedBy)
    }

    @Test
    fun `units a connected app decides win, and cannot be picked here until it no longer decides`() {
        var decided: SharedUnitChoice? = SharedUnitChoice(UnitSystemPreference.IMPERIAL, "OpenVitals")
        val prefs = OpenWatchPreferences(FakeSharedPreferences(), SystemUnitSystemProvider { UnitSystem.METRIC }) { decided }
        val vm = SettingsViewModel(prefs, notifications, elevation, versionName = "0.4.1")
        assertEquals("OpenVitals", vm.uiState.value.unitsDecidedBy)
        assertEquals(UnitSystemPreference.IMPERIAL, vm.uiState.value.unitSystemPreference)

        vm.setUnitSystemPreference(UnitSystemPreference.METRIC)
        assertEquals(UnitSystem.IMPERIAL, prefs.unitSystem)

        decided = null
        vm.refresh()
        assertNull(vm.uiState.value.unitsDecidedBy)
        assertEquals(UnitSystemPreference.SYSTEM, vm.uiState.value.unitSystemPreference)
        assertEquals(UnitSystem.METRIC, prefs.unitSystem)
    }
}
