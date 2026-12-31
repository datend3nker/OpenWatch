package tech.mmarca.openwatch.wear.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WorkoutSport

class GpsSaverTest {
    private val t0 = 1_700_000_040_000L

    private fun fix(seconds: Int, metres: Double, speed: Double? = null) = WorkoutFix(
        epochMillis = t0 + seconds * 1000L,
        latitude = 48.0 + metres / 111_195.0,
        longitude = 11.0,
        accuracyMetres = 5.0,
        speedMetresPerSecond = speed,
    )

    @Test fun `the saver applies to a ski sport always and to another route sport by setting`() {
        assertTrue(GpsSaver.applies(WorkoutSport.DOWNHILL_SKIING, false))
        assertTrue(GpsSaver.applies(WorkoutSport.RUNNING, true))
        assertFalse(GpsSaver.applies(WorkoutSport.RUNNING, false))
        assertFalse(GpsSaver.applies(WorkoutSport.TREADMILL, true))
    }

    @Test fun `the snapshot says the saver is on only with a route`() {
        assertTrue(WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true, gpsSaver = true).snapshot(t0 + 1000).gpsSaver)
        assertFalse(WorkoutTracker(WorkoutSport.RUNNING, t0, useGps = true, gpsSaver = false).snapshot(t0 + 1000).gpsSaver)
        assertFalse(WorkoutTracker(WorkoutSport.RUNNING, t0, useGps = false, gpsSaver = true).snapshot(t0 + 1000).gpsSaver)
    }

    @Test fun `the start button begins at the saver for a ski sport or the setting, else on, and a sport without a route has none`() {
        assertEquals(GpsSaver.Mode.SAVER, GpsSaver.modeFor(WorkoutSport.DOWNHILL_SKIING, false))
        assertEquals(GpsSaver.Mode.SAVER, GpsSaver.modeFor(WorkoutSport.RUNNING, true))
        assertEquals(GpsSaver.Mode.ON, GpsSaver.modeFor(WorkoutSport.RUNNING, false))
        assertNull(GpsSaver.modeFor(WorkoutSport.TREADMILL, true))
    }

    @Test fun `the button goes on, saver, off and round, and each stage says what it hands the recorder`() {
        assertEquals(GpsSaver.Mode.SAVER, GpsSaver.Mode.ON.next())
        assertEquals(GpsSaver.Mode.OFF, GpsSaver.Mode.SAVER.next())
        assertEquals(GpsSaver.Mode.ON, GpsSaver.Mode.OFF.next())
        assertEquals(false, GpsSaver.Mode.ON.saver)
        assertEquals(true, GpsSaver.Mode.SAVER.saver)
        assertNull(GpsSaver.Mode.OFF.saver)
        assertFalse(GpsSaver.Mode.OFF.usesGps)
    }

    @Test fun `a ski workout without GPS has no speed, distance or fix to wait for, and says it recorded without`() {
        val s = WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = false).snapshot(t0 + 1000)

        assertTrue(s.gpsOff)
        assertFalse(s.waitingForFix)
        assertNull(s.distanceMetres)
        assertNull(s.speedMetresPerSecond)
        assertNull(s.maxSpeedMetresPerSecond)
        assertFalse(WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true).snapshot(t0 + 1000).gpsOff)
        assertFalse(WorkoutTracker(WorkoutSport.TREADMILL, t0, useGps = false).snapshot(t0 + 1000).gpsOff)
    }

    @Test fun `the interval is above ten seconds in the saver and one otherwise`() {
        assertEquals(11_000L, GpsSaver.intervalMillis(true))
        assertEquals(1_000L, GpsSaver.intervalMillis(false))
        assertFalse(GpsSaver.keepsRoute(true))
        assertTrue(GpsSaver.keepsRoute(false))
    }

    @Test fun `a ski sport never pauses by itself and the others do`() {
        assertFalse(AutoPause.appliesTo(WorkoutSport.DOWNHILL_SKIING))
        assertFalse(AutoPause.appliesTo(WorkoutSport.SNOWBOARDING))
        assertTrue(AutoPause.appliesTo(WorkoutSport.RUNNING))
    }

    @Test fun `the saver keeps no route yet counts distance and the top speed from sparse fixes`() {
        val tracker = WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true, gpsSaver = true)
        for (i in 0..12) tracker.onFix(fix(i * 10, i * 100.0, speed = if (i == 6) 22.0 else 10.0))

        val finished = tracker.finish(t0 + 130_000)
        assertTrue(finished.route.isEmpty())
        assertEquals(1200.0, finished.distanceMetres!!.toDouble(), 15.0)
        val snapshot = tracker.snapshot(t0 + 130_000)
        assertEquals(22.0, snapshot.maxSpeedMetresPerSecond!!, 0.001)
    }

    @Test fun `without the saver the route is kept`() {
        val tracker = WorkoutTracker(WorkoutSport.RUNNING, t0, useGps = true)
        for (i in 0..30) tracker.onFix(fix(i, i * 3.0))
        assertTrue(tracker.finish(t0 + 30_000).route.isNotEmpty())
    }

    @Test fun `a glitch speed is no top speed`() {
        val tracker = WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true, gpsSaver = true)
        tracker.onFix(fix(0, 0.0, speed = 10.0))
        tracker.onFix(fix(10, 100.0, speed = 300.0))
        assertEquals(10.0, tracker.snapshot(t0 + 10_000).maxSpeedMetresPerSecond!!, 0.001)
    }

    @Test fun `a speed stays current for 25 seconds in the saver`() {
        val tracker = WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true, gpsSaver = true)
        tracker.onFix(fix(0, 0.0, speed = 8.0))
        tracker.onFix(fix(10, 80.0, speed = 8.0))
        assertEquals(8.0, tracker.snapshot(t0 + 30_000).speedMetresPerSecond!!, 0.5)
        assertNull(tracker.snapshot(t0 + 60_000).speedMetresPerSecond)
    }

    @Test fun `a ski workout is not paused by a long stop`() {
        val tracker = WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true, gpsSaver = true)
        for (i in 0..12) tracker.onFix(fix(i * 10, 0.0, speed = 0.0))
        assertFalse(tracker.autoPauseStep(t0 + 130_000))
        assertFalse(tracker.snapshot(t0 + 130_000).paused)
    }

    @Test fun `descent counts falls past the dead band and not the wobble`() {
        val meter = DescentMeter()
        fun at(second: Int, hpa: Float) = meter.onPressure(t0 + second * 1000L, hpa)
        // Hectopascal per metre is about 0.12: 1013.25 -> 1012.89 is a 3 m rise... start high, fall 7.2 hPa, about 66 m.
        for (s in 0 until 60 step 5) at(s, 900f)
        for (s in 60 until 120 step 5) at(s, 900f + 0.05f * ((s / 5) % 2))
        for (s in 120 until 180 step 5) at(s, 907.2f)
        for (s in 180 until 240 step 5) at(s, 907.2f)
        assertTrue(meter.hasReadings)
        assertEquals(66.0, meter.metres.toDouble(), 3.0)
    }

    @Test fun `the fall of the last open bucket counts without another reading`() {
        val meter = DescentMeter()
        for (s in 0 until 10) meter.onPressure(t0 + s * 1000L, 900f)
        for (s in 10 until 20) meter.onPressure(t0 + s * 1000L, 907.2f)
        assertEquals(66.0, meter.metres.toDouble(), 3.0)
    }

    @Test fun `a fall during a pause adds no descent`() {
        val tracker = WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true, gpsSaver = true)
        for (s in 0 until 20) tracker.onPressure(t0 + s * 1000L, 900f)
        tracker.pause(t0 + 20_000)
        for (s in 20 until 60) tracker.onPressure(t0 + s * 1000L, 907.2f)
        tracker.resume(t0 + 60_000)
        for (s in 60 until 90) tracker.onPressure(t0 + s * 1000L, 907.2f)
        assertEquals(0, tracker.snapshot(t0 + 90_000).descentMetres)
    }

    @Test fun `a pause keeps the fall still in the open bucket`() {
        val meter = DescentMeter()
        meter.onPressure(0, 900f)
        meter.onPressure(10_000, 902f)
        val before = meter.metres
        meter.rebase()
        assertTrue(before > 0)
        assertEquals(before, meter.metres)
    }

    @Test fun `a jump the receiver's speed does not explain is dropped in the saver`() {
        val tracker = WorkoutTracker(WorkoutSport.RUNNING, t0, useGps = true, gpsSaver = true)
        tracker.onFix(fix(0, 0.0, speed = 3.0))
        tracker.onFix(fix(11, 110.0, speed = 3.0))
        tracker.onFix(fix(22, 66.0, speed = 3.0))
        assertEquals(66, tracker.snapshot(t0 + 22_000).distanceMetres)
    }

    @Test fun `one wild speed is no top speed of a workout that never moved that fast`() {
        val tracker = WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true, gpsSaver = true)
        tracker.onFix(fix(0, 0.0, speed = 5.0))
        tracker.onFix(fix(11, 55.0, speed = 44.0))
        assertEquals(5.0, tracker.snapshot(t0 + 11_000).maxSpeedMetresPerSecond!!, 0.1)
    }

    @Test fun `no reading no descent`() {
        val meter = DescentMeter()
        assertFalse(meter.hasReadings)
        assertEquals(0, meter.metres)
    }

    @Test fun `the low battery warns once and arms again after a charge`() {
        val w = LowBatteryWarning()
        assertFalse(w.check(40, false))
        assertTrue(w.check(15, false))
        assertFalse(w.check(14, false))
        assertFalse(w.check(10, false))
        assertFalse(w.check(80, true))
        assertTrue(w.check(15, false))
    }

    @Test fun `a charging watch is not warned and an unknown level is ignored`() {
        val w = LowBatteryWarning()
        assertFalse(w.check(10, true))
        assertFalse(w.check(-1, false))
        assertTrue(w.check(10, false))
    }

    @Test fun `cross-country skiing starts on full GPS, pauses by itself and keeps its route`() {
        for (sport in listOf(WorkoutSport.CROSS_COUNTRY_CLASSIC, WorkoutSport.CROSS_COUNTRY_SKATING)) {
            assertEquals(GpsSaver.Mode.ON, GpsSaver.modeFor(sport, setting = false))
            assertTrue(AutoPause.appliesTo(sport))
            val tracker = WorkoutTracker(sport, t0, useGps = true)
            for (i in 0..12) tracker.onFix(fix(i, i * 14.0, speed = 14.0))
            val finished = tracker.finish(t0 + 13_000)
            assertEquals(61, finished.exerciseType)
            assertEquals(sport.id, finished.sportId)
            assertTrue(finished.route.isNotEmpty())
        }
        // 14 m/s down a slope is no glitch for a skier, as it is for a runner (12 m/s)
        val downhillRun = WorkoutTracker(WorkoutSport.DOWNHILL_SKIING, t0, useGps = true).finish(t0 + 1000)
        assertNull(downhillRun.sportId)
    }

    @Test fun `the ski sports map to Health Connect skiing and snowboarding`() {
        assertEquals(WorkoutSport.DOWNHILL_SKIING, WorkoutSport.fromExerciseType(61))
        assertEquals(WorkoutSport.SNOWBOARDING, WorkoutSport.fromExerciseType(62))
        assertEquals(WorkoutSport.DOWNHILL_SKIING, WorkoutSport.fromId("61"))
    }
}
