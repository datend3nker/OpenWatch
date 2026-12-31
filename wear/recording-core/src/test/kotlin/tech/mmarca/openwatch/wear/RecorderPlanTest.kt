package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.HeartRateInterval

class RecorderPlanTest {

    private val settings = WatchPreferences(
        heartRateDay = HeartRateInterval.POWER_SAVE,
        heartRateSource = MeasurementSource.RAW_SENSOR,
        hrvSource = MeasurementSource.RAW_SENSOR,
        syncedSleepHold = false,
        skinTemperature = true,
        spo2AtNight = true,
    )

    /** Everything granted and present, worn, daytime, no hold, no workout. */
    private val day = RecorderPlan.Inputs(
        heartRateGranted = true,
        stepsGranted = true,
        skinTemperatureGranted = true,
        oxygenSaturationGranted = true,
        settings = settings,
        hasStepCounter = true,
        hasAccelerometer = true,
        hasBarometer = true,
        worn = true,
        bedtime = false,
        sleepHolding = false,
        workout = false,
    )

    @Test
    fun `by day on the wrist the heart rate runs at the day setting from the chosen source`() {
        val plan = RecorderPlan.decide(day.copy(settings = settings.copy(heartRateSource = MeasurementSource.SAMSUNG_PLATFORM)))

        assertEquals(HeartRateInterval.POWER_SAVE, plan.heartRate)
        assertEquals(MeasurementSource.SAMSUNG_PLATFORM, plan.heartRateSource)
        assertTrue(plan.steps && plan.sleepMinutes && plan.ascent && plan.nightHrv && plan.spo2)
        assertFalse("skin temperature only while sleep is held", plan.skinTemperature)
    }

    @Test
    fun `the pulse-wave log runs only when switched on, on the wrist, outside a workout and a sleep hold`() {
        val on = day.copy(settings = settings.copy(pulseWaveLog = true))
        assertFalse("off by default", RecorderPlan.decide(day).pulseWave)
        assertTrue(RecorderPlan.decide(on).pulseWave)
        assertFalse(RecorderPlan.decide(on.copy(worn = false)).pulseWave)
        assertFalse(RecorderPlan.decide(on.copy(workout = true)).pulseWave)
        assertFalse(RecorderPlan.decide(on.copy(sleepHolding = true)).pulseWave)
        assertFalse(RecorderPlan.decide(on.copy(heartRateGranted = false)).pulseWave)
    }

    @Test
    fun `the daytime HRV is off by default, and on only with the setting, on the wrist and outside a workout`() {
        assertFalse(RecorderPlan.decide(day).daytimeHrv)
        val on = day.copy(settings = settings.copy(daytimeHrv = true))
        assertTrue(RecorderPlan.decide(on).daytimeHrv)
        assertFalse("off the wrist", RecorderPlan.decide(on.copy(worn = false)).daytimeHrv)
        assertFalse("in a workout", RecorderPlan.decide(on.copy(workout = true)).daytimeHrv)
        assertFalse("no heart rate grant", RecorderPlan.decide(on.copy(heartRateGranted = false)).daytimeHrv)
    }

    @Test
    fun `the minutes read the vendor's movement only where the wearer chose its platform`() {
        val offered = day.copy(hasPlatformMotion = true)
        assertFalse("never asked without the opt-in", RecorderPlan.decide(offered).platformMotion)

        val heartRate = offered.copy(settings = settings.copy(heartRateSource = MeasurementSource.SAMSUNG_PLATFORM))
        assertTrue(RecorderPlan.decide(heartRate).platformMotion)
        assertTrue(RecorderPlan.decide(offered.copy(settings = settings.copy(hrvSource = MeasurementSource.SAMSUNG_PPG))).platformMotion)

        assertFalse("switched off", RecorderPlan.decide(heartRate.copy(settings = heartRate.settings.copy(platformMotion = false))).platformMotion)
        assertFalse("no collector", RecorderPlan.decide(heartRate.copy(hasPlatformMotion = false)).platformMotion)
        assertFalse("the platform asks the steps' grant", RecorderPlan.decide(heartRate.copy(stepsGranted = false)).platformMotion)
        assertTrue("a workout keeps it", RecorderPlan.decide(heartRate.copy(workout = true)).platformMotion)
    }

    @Test
    fun `bedtime mode and a sleep hold both measure at the full rate`() {
        assertEquals(HeartRateSchedule.FULL_RATE, RecorderPlan.decide(day.copy(bedtime = true)).heartRate)

        val held = RecorderPlan.decide(day.copy(sleepHolding = true))
        assertEquals(HeartRateSchedule.FULL_RATE, held.heartRate)
        assertTrue(held.skinTemperature)
    }

    @Test
    fun `off the wrist the heart rate and skin temperature rest, unless a workout runs`() {
        val resting = RecorderPlan.decide(day.copy(worn = false, sleepHolding = true))
        assertEquals(HeartRateInterval.OFF, resting.heartRate)
        assertFalse(resting.skinTemperature)
        assertTrue("only the steps go on", !resting.sleepMinutes && resting.steps)

        assertEquals(HeartRateSchedule.FULL_RATE, RecorderPlan.decide(day.copy(worn = false, workout = true)).heartRate)
    }

    @Test
    fun `off the wrist only the step counter stays, so the vendor platform is let go`() {
        val all = day.copy(worn = false, hasPlatformMotion = true, settings = settings.copy(nightHrv = true, spo2AtNight = true))
        val resting = RecorderPlan.decide(all)
        assertFalse(resting.sleepMinutes)
        assertFalse(resting.platformMotion)
        assertFalse(resting.ascent)
        assertFalse(resting.nightHrv)
        assertFalse(resting.spo2)
        assertTrue(resting.steps)
        assertTrue("a workout keeps them", RecorderPlan.decide(all.copy(workout = true)).sleepMinutes)
    }

    @Test
    fun `skin temperature records whenever the watch is worn only where the source can and the wearer chose it`() {
        val allDay = day.copy(skinAllDay = true, settings = settings.copy(skinAllDay = true))
        assertTrue(RecorderPlan.decide(allDay).skinTemperature)
        assertTrue(RecorderPlan.decide(allDay).skinAllDay)
        assertFalse("not chosen: only asleep", RecorderPlan.decide(day.copy(skinAllDay = true)).skinTemperature)
        assertFalse("chosen, but the source cannot", RecorderPlan.decide(day.copy(settings = settings.copy(skinAllDay = true))).skinTemperature)
        assertFalse("no all day without the skin switch", RecorderPlan.decide(allDay.copy(settings = settings.copy(skinAllDay = true, skinTemperature = false))).skinAllDay)
        assertFalse("off the wrist it rests", RecorderPlan.decide(allDay.copy(worn = false)).skinTemperature)
        assertFalse("the setting still rules", RecorderPlan.decide(allDay.copy(settings = settings.copy(skinTemperature = false, skinAllDay = true))).skinTemperature)
        assertFalse("and the grant", RecorderPlan.decide(allDay.copy(skinTemperatureGranted = false)).skinTemperature)
    }

    @Test
    fun `a workout reads the sensor live, whatever the source setting, and the day goes back to it`() {
        val samsung = day.copy(settings = settings.copy(heartRateSource = MeasurementSource.SAMSUNG_PLATFORM))

        val workout = RecorderPlan.decide(samsung.copy(workout = true))
        assertTrue(workout.heartRateLive)
        assertEquals(MeasurementSource.RAW_SENSOR, workout.heartRateSource)
        assertEquals(HeartRateSchedule.FULL_RATE, workout.heartRate)

        val after = RecorderPlan.decide(samsung)
        assertFalse(after.heartRateLive)
        assertEquals(MeasurementSource.SAMSUNG_PLATFORM, after.heartRateSource)
        assertFalse(
            "nothing to read live without the grant",
            RecorderPlan.decide(samsung.copy(workout = true, heartRateGranted = false)).heartRateLive,
        )
    }

    @Test
    fun `the recovery after a workout keeps the heart rate live from the sensor, off the wrist too`() {
        val plan = RecorderPlan.decide(day.copy(recovering = true, worn = false, settings = settings.copy(heartRateSource = MeasurementSource.SAMSUNG_PLATFORM)))

        assertTrue(plan.heartRateLive)
        assertEquals(HeartRateSchedule.FULL_RATE, plan.heartRate)
        assertEquals(MeasurementSource.RAW_SENSOR, plan.heartRateSource)
    }

    @Test
    fun `without the heart rate grant nothing that reads the heart sensor runs`() {
        val plan = RecorderPlan.decide(day.copy(heartRateGranted = false, sleepHolding = true, workout = true))

        assertEquals(HeartRateInterval.OFF, plan.heartRate)
        assertFalse(plan.nightHrv || plan.skinTemperature || plan.spo2)
        assertTrue("the accelerometer and the barometer need no grant", plan.sleepMinutes && plan.ascent)
    }

    @Test
    fun `steps need their grant and a counter, the others their sensor`() {
        assertFalse(RecorderPlan.decide(day.copy(stepsGranted = false)).steps)
        assertFalse(RecorderPlan.decide(day.copy(hasStepCounter = false)).steps)
        assertFalse(RecorderPlan.decide(day.copy(hasBarometer = false)).ascent)
        assertFalse(RecorderPlan.decide(day.copy(hasAccelerometer = false)).sleepMinutes)
    }

    @Test
    fun `the steps come as they happen only while the app is on screen, and not in a workout`() {
        assertFalse(RecorderPlan.decide(day).stepsLive)
        val shown = day.copy(interactive = true)
        assertTrue(RecorderPlan.decide(shown).stepsLive)
        assertFalse("the workout counts its own", RecorderPlan.decide(shown.copy(workout = true)).stepsLive)
        assertFalse(RecorderPlan.decide(shown.copy(recovering = true)).stepsLive)
        assertFalse("no counter to hurry without the grant", RecorderPlan.decide(shown.copy(stepsGranted = false)).stepsLive)
    }

    @Test
    fun `the Samsung night measurements need their own switch and grant`() {
        val night = day.copy(sleepHolding = true)

        assertFalse(RecorderPlan.decide(night.copy(settings = settings.copy(skinTemperature = false))).skinTemperature)
        assertFalse(RecorderPlan.decide(night.copy(skinTemperatureGranted = false)).skinTemperature)
        assertFalse(RecorderPlan.decide(night.copy(settings = settings.copy(spo2AtNight = false))).spo2)
        assertFalse(RecorderPlan.decide(night.copy(oxygenSaturationGranted = false)).spo2)
    }
}
