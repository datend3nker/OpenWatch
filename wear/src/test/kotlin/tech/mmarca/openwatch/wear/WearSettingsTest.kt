package tech.mmarca.openwatch.wear

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSensor
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.openwatch.wearlink.HeartRateInterval

/** The sleep hold's default, and what counts as a choice that outlives it. */
@RunWith(AndroidJUnit4::class)
class WearSettingsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("wear_settings", Context.MODE_PRIVATE)

    @Test
    fun `an update edits the record just read, so one edit cannot restore what another switched off`() {
        WearSettings.update(context) { it.copy(sleepRatingPrompt = true) }
        WearSettings.update(context) { it.copy(sleepRatingPrompt = false) }
        val updated = WearSettings.update(context) { it.copy(maxHeartRate = 181) }
        assertFalse(updated.sleepRatingPrompt)
        assertFalse(WearSettings.read(context).sleepRatingPrompt)
        assertEquals(181, WearSettings.read(context).maxHeartRate)
    }

    @Test
    fun `without a choice the hold is synced exactly where the heart rate sensor wakes the watch`() {
        assertTrue(WearSettings.syncedSleepHoldOf(choice = null, legacySynced = false, wakeUpHeartRate = true))
        assertFalse(WearSettings.syncedSleepHoldOf(choice = null, legacySynced = false, wakeUpHeartRate = false))
    }

    @Test
    fun `a choice holds whatever the sensor, and so does a synced hold an earlier build stored`() {
        assertFalse(WearSettings.syncedSleepHoldOf(choice = "lock", legacySynced = true, wakeUpHeartRate = true))
        assertTrue(WearSettings.syncedSleepHoldOf(choice = "synced", legacySynced = false, wakeUpHeartRate = false))
        assertTrue(WearSettings.syncedSleepHoldOf(choice = null, legacySynced = true, wakeUpHeartRate = false))
    }

    @Test
    fun `the phone setting another value records no choice of the hold, changing the hold does`() {
        addHeartRateSensor(wakeUp = true)
        assertTrue(WearSettings.syncedSleepHold(context))

        WearSettings.write(context, WearSettings.read(context).copy(maxHeartRate = 182))
        assertNull(prefs.getString("sleep_hold_choice", null))
        assertTrue(WearSettings.syncedSleepHold(context))

        WearSettings.write(context, WearSettings.read(context).copy(syncedSleepHold = false))
        assertEquals("lock", prefs.getString("sleep_hold_choice", null))
        assertFalse(WearSettings.syncedSleepHold(context))
        assertFalse("an older build reads the same hold", prefs.getBoolean("synced_sleep_hold", true))
    }

    @Test
    fun `the phone's body profile is kept under its own keys, and none clears it`() {
        val profile = WearSettings.read(context).copy(weightHectograms = 702, heightCm = 178, birthYear = 1990, sex = BiologicalSex.FEMALE)

        WearSettings.write(context, profile)

        assertEquals(702, prefs.getInt("body_weight_hg", 0))
        assertEquals(178, prefs.getInt("body_height_cm", 0))
        assertEquals(1990, prefs.getInt("birth_year", 0))
        assertEquals("f", prefs.getString("sex", null))
        assertEquals(profile, WearSettings.read(context))

        WearSettings.write(context, profile.copy(weightHectograms = null, sex = null))
        assertNull(WearSettings.read(context).weightHectograms)
        assertNull(prefs.getString("sex", null))
    }

    @Test
    fun `the move reminder's pause outlives a write of the other settings and ends when it is switched on again`() {
        WearSettings.pauseMoveReminderUntil(context, 5_000L)

        WearSettings.write(context, WearSettings.read(context).copy(autoPause = false))
        assertEquals(5_000L, WearSettings.moveReminderPausedUntil(context))

        WearSettings.write(context, WearSettings.read(context).copy(moveReminder = false))
        WearSettings.write(context, WearSettings.read(context).copy(moveReminder = true))
        assertEquals(0L, WearSettings.moveReminderPausedUntil(context))
    }

    @Test
    fun `the unit system is metric until chosen, kept by name, and outlives a write of the other settings`() {
        assertEquals(UnitSystem.METRIC, WearSettings.read(context).unitSystem)

        WearSettings.write(context, WearSettings.read(context).copy(maxHeartRate = 182))
        assertNull("a write of another setting chooses no unit system", prefs.getString("unit_system", null))

        WearSettings.setUnitSystem(context, UnitSystem.IMPERIAL)
        assertEquals("IMPERIAL", prefs.getString("unit_system", null))
        WearSettings.write(context, WearSettings.read(context).copy(restingHeartRate = 52))
        assertEquals(UnitSystem.IMPERIAL, WearSettings.read(context).unitSystem)

        prefs.edit(commit = true) { putString("unit_system", "NAUTICAL") }
        assertEquals(UnitSystem.METRIC, WearSettings.unitSystem(context))
    }

    @Test
    fun `auto-pause and workout detection are on until switched off, under their own keys`() {
        assertTrue(WearSettings.read(context).autoPause && WearSettings.read(context).autoDetect)

        WearSettings.write(context, WearSettings.read(context).copy(autoPause = false))
        assertFalse(prefs.getBoolean("auto_pause", true))
        assertTrue(prefs.getBoolean("auto_detect", false))

        WearSettings.write(context, WearSettings.read(context).copy(autoDetect = false))
        assertEquals(false to false, WearSettings.read(context).let { it.autoPause to it.autoDetect })
    }

    @Test
    fun `sweat loss is off until switched on, under its own key`() {
        assertFalse(WearSettings.read(context).sweatLoss)

        WearSettings.write(context, WearSettings.read(context).copy(sweatLoss = true))
        assertTrue(prefs.getBoolean("sweat_loss", false))
        assertTrue(WearSettings.read(context).sweatLoss)

        WearSettings.write(context, WearSettings.read(context).copy(sweatLoss = false))
        assertFalse(WearSettings.read(context).sweatLoss)
    }

    @Test
    fun `a watch whose heart rate sensor cannot wake it keeps the lock by default`() {
        addHeartRateSensor(wakeUp = false)

        assertFalse(WearSettings.syncedSleepHold(context))
        WearSettings.setSyncedSleepHold(context, true)
        assertTrue(WearSettings.syncedSleepHold(context))
    }

    @Test
    fun `the settings state follows a write from the phone and one from the watch`() {
        val settings = WearSettingsState(context)
        assertEquals(HeartRateInterval.EVERY_10_SECONDS, settings.state.value.heartRateDay)

        // The phone's SET_PREF writes every setting at once.
        WearSettings.write(context, WearSettings.read(context).copy(heartRateDay = HeartRateInterval.POWER_SAVE))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(HeartRateInterval.POWER_SAVE, settings.state.value.heartRateDay)

        WearSettings.setSpo2AtNight(context, true)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(settings.state.value.spo2AtNight)
    }

    private fun addHeartRateSensor(wakeUp: Boolean) {
        val sensor = ShadowSensor.newInstance(Sensor.TYPE_HEART_RATE)
        shadowOf(sensor).setWakeUpFlag(wakeUp)
        shadowOf(context.getSystemService(SensorManager::class.java)).addSensor(sensor)
    }
}
