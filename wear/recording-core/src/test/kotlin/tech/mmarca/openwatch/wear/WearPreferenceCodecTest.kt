package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkPreferences

class WearPreferenceCodecTest {

    private val defaults = WatchPreferences(
        heartRateDay = HeartRateInterval.EVERY_10_SECONDS,
        heartRateSource = MeasurementSource.RAW_SENSOR,
        hrvSource = MeasurementSource.RAW_SENSOR,
        syncedSleepHold = false,
        skinTemperature = false,
        spo2AtNight = false,
    )
    private val samsung = WatchAbilities(offered = setOf(MeasurementSource.SAMSUNG_PLATFORM), skin = true, spo2 = true, skinGranted = true)
    private val pixel = WatchAbilities()
    private val pixelRaw = WatchAbilities(skin = true, skinSensor = true, skinGranted = true)

    @Test
    fun `every setting and ability goes out as a token`() {
        assertEquals(
            mapOf(
                "hr_day" to "10", "hr_source" to "sensor", "hrv_source" to "sensor", "sleep_hold" to "lock",
                "skin" to "0", "skin_all_day" to "0", "spo2" to "0", "hr_max" to "0", "hr_rest" to "0",
                "body_hg" to "0", "body_cm" to "0", "birth_year" to "0", "sex" to "0",
                "goal_steps" to "8000", "goal_kcal" to "400", "goal_water" to "2000",
                "auto_pause" to "1", "auto_detect" to "1",
                "night_hrv" to "1", "pulse_wave_log" to "0", "daytime_hrv" to "0", "auto_start" to "0", "run_dynamics" to "1", "pool_length" to "25", "record_motion" to "0",
                "sweat_loss" to "0", "platform_motion" to "1", "units" to "metric",
                "samsung" to "1", "skin_sensor" to "0", "skin_granted" to "1", "spo2_granted" to "0",
                "move_reminder" to "1", "move_start" to "8", "move_end" to "21",
                "move_day_1" to "1", "move_day_2" to "1", "move_day_3" to "1", "move_day_4" to "1",
                "move_day_5" to "1", "move_day_6" to "1", "move_day_7" to "1",
            ),
            WearPreferenceCodec.encode(defaults, samsung),
        )
    }

    @Test
    fun `skin_sensor goes out as 1 with the raw Pixel sensor and 0 without it`() {
        assertEquals("1", WearPreferenceCodec.encode(defaults, pixelRaw)[WearLinkPreferences.SKIN_SENSOR])
        assertEquals("0", WearPreferenceCodec.encode(defaults, pixel)[WearLinkPreferences.SKIN_SENSOR])
        assertEquals("0", WearPreferenceCodec.encode(defaults, samsung)[WearLinkPreferences.SKIN_SENSOR])
    }

    @Test
    fun `an older watch's reply without the skin_sensor token behaves like skin_sensor 0`() {
        // The phone only gates on what encode emits; a pre-token watch never sends the key,
        // so an absent entry must read as false, not as an unknown ability.
        val oldWatchReply = WearPreferenceCodec.encode(defaults, pixel) - WearLinkPreferences.SKIN_SENSOR
        assertEquals(null, oldWatchReply[WearLinkPreferences.SKIN_SENSOR])
        assertEquals("0", WearPreferenceCodec.encode(defaults, pixel)[WearLinkPreferences.SKIN_SENSOR])
        // And the watch side refuses skin on such a watch, the same as an explicit 0.
        assertNull(WearPreferenceCodec.apply(defaults, pixel, WearLinkPreferences.SKIN_TEMPERATURE, WearLinkPreferences.ON))
        assertEquals(true, WearPreferenceCodec.apply(defaults, pixelRaw, WearLinkPreferences.SKIN_TEMPERATURE, WearLinkPreferences.ON)!!.skinTemperature)
    }

    @Test
    fun `each setting can be changed and comes back the same`() {
        var p = defaults
        for ((key, value) in listOf(
            "hr_day" to "600", "hr_source" to "samsung", "hrv_source" to "samsung", "sleep_hold" to "synced", "skin" to "1", "spo2" to "1",
            "auto_pause" to "0", "auto_detect" to "0", "units" to "imperial",
            "night_hrv" to "0", "pulse_wave_log" to "1", "daytime_hrv" to "1", "auto_start" to "1", "run_dynamics" to "0", "record_motion" to "1",
            "sweat_loss" to "1", "platform_motion" to "0",
        )) {
            p = WearPreferenceCodec.apply(p, samsung, key, value)!!
            assertEquals(value, WearPreferenceCodec.encode(p, samsung)[key])
        }
    }

    @Test
    fun `an unknown key, a bad value, an ability or a Samsung choice without the platform is refused`() {
        assertNull(WearPreferenceCodec.apply(defaults, samsung, "nope", "1"))
        assertNull(WearPreferenceCodec.apply(defaults, samsung, "hr_day", "0"))
        assertNull(WearPreferenceCodec.apply(defaults, samsung, "sleep_hold", "maybe"))
        assertNull(WearPreferenceCodec.apply(defaults, samsung, "samsung", "0"))
        assertNull(WearPreferenceCodec.apply(defaults, pixel, "hr_source", "samsung"))
        assertNull(WearPreferenceCodec.apply(defaults, pixel, "skin", "1"))
        assertNull(WearPreferenceCodec.apply(defaults, pixel, "units", "furlongs"))
        assertNull(WearPreferenceCodec.apply(defaults, pixel, "auto_pause", "yes"))
        assertEquals(defaults, WearPreferenceCodec.apply(defaults, pixel, "skin", "0"))
    }

    @Test
    fun `the raw Pixel skin sensor opens skin but never SpO2`() {
        assertEquals(true, WearPreferenceCodec.apply(defaults, pixelRaw, "skin", "1")!!.skinTemperature)
        assertNull(WearPreferenceCodec.apply(defaults, pixelRaw, "spo2", "1"))
    }

    @Test
    fun `the green PPG is an HRV source only, and only with its grant`() {
        val granted = samsung.copy(offered = samsung.offered + MeasurementSource.SAMSUNG_PPG)
        val chosen = WearPreferenceCodec.apply(defaults, granted, "hrv_source", "samsung_ppg")!!
        assertEquals(MeasurementSource.SAMSUNG_PPG, chosen.hrvSource)
        assertEquals("samsung_ppg", WearPreferenceCodec.encode(chosen, granted)["hrv_source"])
        assertNull("without the grant", WearPreferenceCodec.apply(defaults, samsung, "hrv_source", "samsung_ppg"))
        assertNull("without the platform", WearPreferenceCodec.apply(defaults, pixel, "hrv_source", "samsung_ppg"))
        assertNull("never the heart rate's", WearPreferenceCodec.apply(defaults, granted, "hr_source", "samsung_ppg"))
    }

    @Test
    fun `the zones' heart rates take whole bpm in range, and 0 clears them`() {
        val set = WearPreferenceCodec.apply(defaults, pixel, "hr_max", "187")!!
        assertEquals(187, set.maxHeartRate)
        assertEquals(null, WearPreferenceCodec.apply(set, pixel, "hr_max", "0")!!.maxHeartRate)
        assertEquals(52, WearPreferenceCodec.apply(defaults, pixel, "hr_rest", "52")!!.restingHeartRate)
        assertNull(WearPreferenceCodec.apply(defaults, pixel, "hr_max", "40"))
        assertNull(WearPreferenceCodec.apply(defaults, pixel, "hr_rest", "x"))
    }

    @Test
    fun `the profile takes whole numbers in range and a sex token, 0 clears it, and it is the figures' body`() {
        var p = defaults
        for ((key, value) in listOf("body_hg", "702", "body_cm", "178", "birth_year", "1990", "sex", "f").chunked(2).map { it[0] to it[1] }) {
            p = WearPreferenceCodec.apply(p, pixel, key, value)!!
            assertEquals(value, WearPreferenceCodec.encode(p, pixel)[key])
        }

        assertEquals(BodyProfile(birthYear = 1990, weightKg = 70.2, heightCm = 178.0, sex = BiologicalSex.FEMALE), p.bodyProfile())
        assertEquals(null, WearPreferenceCodec.apply(p, pixel, "body_hg", "0")!!.weightHectograms)
        assertEquals(null, WearPreferenceCodec.apply(p, pixel, "sex", "0")!!.sex)
        assertEquals(BiologicalSex.MALE, WearPreferenceCodec.apply(p, pixel, "sex", "m")!!.sex)
        assertNull(WearPreferenceCodec.apply(p, pixel, "body_hg", "150"))
        assertNull(WearPreferenceCodec.apply(p, pixel, "body_cm", "300"))
        assertNull(WearPreferenceCodec.apply(p, pixel, "birth_year", "1850"))
        assertNull(WearPreferenceCodec.apply(p, pixel, "sex", "x"))
        assertEquals(BodyProfile(), defaults.bodyProfile())
    }

    @Test
    fun `the zones rest on the phone's heart rates, and there are none without a maximum`() {
        assertNull(defaults.zoneBasis())
        assertNull("a resting rate alone is no zones", defaults.copy(restingHeartRate = 52).zoneBasis())
        assertEquals(HeartRateZones.Basis(maxBpm = 176), defaults.copy(maxHeartRate = 176).zoneBasis())
        assertEquals(
            HeartRateZones.Basis(maxBpm = 176, restingBpm = 52),
            defaults.copy(maxHeartRate = 176, restingHeartRate = 52).zoneBasis(),
        )
    }

    @Test
    fun `the daily goals take whole numbers in OpenLink's range, and 0 switches a step or energy goal off`() {
        val steps = WearPreferenceCodec.apply(defaults, pixel, "goal_steps", "12000")!!
        assertEquals(12_000, steps.stepGoal)
        assertEquals("12000", WearPreferenceCodec.encode(steps, pixel)["goal_steps"])
        val off = WearPreferenceCodec.apply(steps, pixel, "goal_steps", "0")!!
        assertNull(off.stepGoal)
        assertEquals("0", WearPreferenceCodec.encode(off, pixel)["goal_steps"])
        assertEquals(500, WearPreferenceCodec.apply(defaults, pixel, "goal_kcal", "500")!!.activeKcalGoal)
        assertEquals(2_500, WearPreferenceCodec.apply(defaults, pixel, "goal_water", "2500")!!.waterGoalMl)
        assertNull(WearPreferenceCodec.apply(defaults, pixel, "goal_steps", "50"))
        assertNull(WearPreferenceCodec.apply(defaults, pixel, "goal_kcal", "x"))
        assertNull("a water goal is always there", WearPreferenceCodec.apply(defaults, pixel, "goal_water", "0"))
    }
}
