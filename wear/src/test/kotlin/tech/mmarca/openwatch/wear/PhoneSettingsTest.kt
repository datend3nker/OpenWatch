package tech.mmarca.openwatch.wear

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.DayOfWeek
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wear.sources.SourceChoice
import tech.mmarca.openwatch.wear.sources.SourceChoices
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkPreferences as Preferences
import tech.mmarca.openwatch.wearlink.WearLinkSettings
import tech.mmarca.openwatch.wearlink.WearLinkSettings.Control

/**
 * The settings the watch describes for the phone: the phone sends back only what it was handed,
 * so every value a described setting offers has to be one `SET_PREF` takes.
 */
@RunWith(AndroidJUnit4::class)
class PhoneSettingsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val preferences = WatchPreferences(
        heartRateDay = HeartRateInterval.EVERY_10_SECONDS,
        heartRateSource = MeasurementSource.RAW_SENSOR,
        hrvSource = MeasurementSource.RAW_SENSOR,
        syncedSleepHold = false,
        skinTemperature = false,
        spo2AtNight = false,
    )

    /** A watch with a vendor's platform, whose green PPG still waits for its grant on the watch. */
    private val abilities = WatchAbilities(offered = setOf(MeasurementSource.SAMSUNG_PLATFORM), skin = true, spo2 = true)
    private val sensor = SourceChoice(MeasurementSource.RAW_SENSOR, R.string.settings_units_metric)
    private val platform = SourceChoice(MeasurementSource.SAMSUNG_PLATFORM, R.string.settings_units_imperial)
    private val ungranted = SourceChoice(MeasurementSource.SAMSUNG_PPG, R.string.settings_units, permission = "a.grant.of.the.watch")
    private val choices = SourceChoices(
        heartRate = listOf(sensor, platform),
        hrv = listOf(sensor, platform, ungranted),
        note = R.string.settings_units,
        refused = flowOf(false),
        refusedNote = R.string.settings_units,
    )

    private fun described(
        skin: Boolean = true,
        spo2: Boolean = true,
        sources: SourceChoices? = choices,
        vendorExtras: Boolean = true,
        rawMotion: Boolean = true,
        skinAllDay: Boolean = false,
        held: WatchPreferences = preferences,
    ) =
        PhoneSettings.describe(
            context, held, abilities.copy(skinAllDay = skinAllDay), sources, skinAvailable = skin, spo2Available = spo2,
            sweatLossListed = vendorExtras, platformMotionAvailable = vendorExtras, rawMotionAvailable = rawMotion, skinAllDay = skinAllDay,
        )

    private fun valuesOf(control: Control): List<String> = when (control) {
        is Control.Switch -> listOf(control.on, control.off)
        is Control.Choice -> control.options.map { it.value }
        is Control.Number -> listOfNotNull(control.min.toString(), control.max.toString(), control.none?.value)
    }

    @Test
    fun `every value a described setting can send is one the watch takes`() {
        val settings = described()
        assertTrue(settings.isNotEmpty())
        for (setting in settings) {
            val values = valuesOf(setting.control)
            for (value in values) {
                assertNotNull("${setting.key} takes $value", WearPreferenceCodec.apply(preferences, abilities, setting.key, value))
            }
            if (setting.control !is Control.Number) assertTrue("${setting.key} holds one of its values", setting.value in values)
        }
    }

    @Test
    fun `the move reminder's hours and days are the phone's to change, and never cross`() {
        val move = described().filter { it.key.startsWith("move_") }
        assertEquals(10, move.size)
        assertEquals(1, described(held = preferences.copy(moveReminder = false)).count { it.key.startsWith("move_") })

        fun apply(key: String, value: String) = WearPreferenceCodec.apply(preferences, abilities, key, value)
        assertEquals(MoveHours(startHour = 9), apply(Preferences.MOVE_START_HOUR, "9")?.moveHours)
        assertEquals(MoveHours(endHour = 24), apply(Preferences.MOVE_END_HOUR, "24")?.moveHours)
        assertEquals(MoveHours(days = DayOfWeek.entries.toSet() - DayOfWeek.SUNDAY), apply(Preferences.moveDay(7), Preferences.OFF)?.moveHours)
        assertNull(apply(Preferences.MOVE_START_HOUR, "21"))
        assertNull(apply(Preferences.MOVE_END_HOUR, "8"))
        assertNull(apply(Preferences.moveDay(8), Preferences.ON))
    }

    @Test
    fun `the description reaches the phone as the watch wrote it, long texts too`() {
        val settings = described()
        assertTrue("an info longer than one line's text", settings.any { it.info.toByteArray().size > WearLinkSettings.CHUNK_BYTES })

        assertEquals(settings, WearLinkSettings.parse(WearLinkSettings.lines(settings)))
    }

    @Test
    fun `a source behind a grant of the watch's is not offered before the grant is in`() {
        val hrv = described().single { it.key == Preferences.HRV_SOURCE }.control as Control.Choice

        assertEquals(listOf(Preferences.SENSOR, Preferences.SAMSUNG), hrv.options.map { it.value })
    }

    @Test
    fun `what the watch cannot offer is left out`() {
        val keys = described(skin = false, spo2 = false, sources = null, vendorExtras = false, rawMotion = false).map { it.key }

        assertFalse(Preferences.SKIN_TEMPERATURE in keys)
        assertFalse(Preferences.SPO2 in keys)
        assertFalse(Preferences.HEART_RATE_SOURCE in keys)
        assertFalse(Preferences.HRV_SOURCE in keys)
        assertFalse(Preferences.SWEAT_LOSS in keys)
        assertFalse(Preferences.PLATFORM_MOTION in keys)
        assertFalse("raw motion only in a debuggable build", Preferences.RECORD_MOTION in keys)
        assertTrue(Preferences.HEART_RATE_DAY in keys)
        assertTrue(Preferences.NIGHT_HRV in keys)
        assertTrue(Preferences.DAYTIME_HRV in keys)
    }

    @Test
    fun `all day is a setting of its own, under the skin switch, where the source can`() {
        val skinOn = preferences.copy(skinTemperature = true)
        val allDay = described(skinAllDay = true, held = skinOn).single { it.key == Preferences.SKIN_ALL_DAY }
        assertEquals(context.getString(R.string.phone_settings_skin_all_day), allDay.title)
        assertEquals(context.getString(R.string.phone_settings_skin_all_day_explained), allDay.info)
        assertEquals("off until the wearer switches it on", Preferences.OFF, allDay.value)
        // The skin switch keeps its words: switched on, it still records only asleep.
        assertEquals(context.getString(R.string.phone_settings_skin), described(skinAllDay = true, held = skinOn).single { it.key == Preferences.SKIN_TEMPERATURE }.title)

        assertTrue("not without the skin switch", described(skinAllDay = true).none { it.key == Preferences.SKIN_ALL_DAY })
        assertTrue("nor where the source cannot", described(held = skinOn).none { it.key == Preferences.SKIN_ALL_DAY })
    }

    @Test
    fun `the phone may switch all day on only where the source can`() {
        val skinOn = preferences.copy(skinTemperature = true)
        assertEquals(true, WearPreferenceCodec.apply(skinOn, abilities.copy(skinAllDay = true), Preferences.SKIN_ALL_DAY, Preferences.ON)?.skinAllDay)
        assertEquals(null, WearPreferenceCodec.apply(skinOn, abilities, Preferences.SKIN_ALL_DAY, Preferences.ON))
        assertEquals(false, WearPreferenceCodec.apply(skinOn.copy(skinAllDay = true), abilities, Preferences.SKIN_ALL_DAY, Preferences.OFF)?.skinAllDay)
    }
}
