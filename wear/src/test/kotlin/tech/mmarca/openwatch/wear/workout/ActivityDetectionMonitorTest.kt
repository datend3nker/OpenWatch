package tech.mmarca.openwatch.wear.workout

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.MetricStore
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.WearMetrics
import tech.mmarca.openwatch.wear.WearSettings
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WorkoutSport

/** What the offer of a walk the watch saw reads from a real store: offered once, not during a workout, not when switched off. */
@RunWith(AndroidJUnit4::class)
class ActivityDetectionMonitorTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = MetricStore(app, name = null)

    /** A minute boundary. */
    private val t0 = 1_700_000_040_000L
    private var now = t0
    private var settings = SETTINGS
    private var running = false
    private var runningStart: Long? = null
    private val monitor = ActivityDetectionMonitor(
        app, store, DebugProtocol.of(app), settings = { settings }, workoutRunning = { running }, clock = { now },
        runningStartMillis = { runningStart },
    )

    @After
    fun close() = store.close()

    /** [minutes] of a brisk walk from [from], at [steps] a minute, and now half a minute after the last. */
    private fun walk(from: Long, minutes: Int, steps: Int = 110) {
        store.putAll(WearMetrics.STEPS, List(minutes) { WearLinkProtocol.StepMinute(from + it * 60_000L, steps) })
        now = from + minutes * 60_000L + 30_000L
    }

    @Test
    fun `a walk of a quarter hour is offered once, from where it began`() {
        walk(t0 + 60_000L, 15)

        val found = monitor.look()

        assertEquals(WorkoutSport.WALKING, found?.sport)
        assertEquals(t0 + 60_000L, found?.startMillis)
        assertEquals(15, found?.minutes)
        now += 60_000L
        assertNull("offered once", monitor.look())
    }

    @Test
    fun `nothing is offered while a workout runs, and its minutes are no walk afterwards`() {
        walk(t0 + 60_000L, 15)
        running = true
        assertNull(monitor.look())

        running = false
        now += 60_000L
        assertNull(monitor.look())
    }

    @Test
    fun `nothing begins within ten minutes of a saved workout's end`() {
        val end = t0 + 30 * 60_000L
        val swim = WearLinkWorkout(t0, end, WorkoutSport.SWIMMING_POOL.exerciseType, null, null, null)
        assertTrue(WorkoutStore(MetricStoreWorkoutRows(store)).finish(swim, end))
        walk(end + 60_000L, 15)

        assertNull(monitor.look())

        walk(end + 30 * 60_000L, 15)
        assertEquals(end + 30 * 60_000L, monitor.look()?.startMillis)
    }

    @Test
    fun `a workout the detection ended itself asks for no wait, after a restart too`() {
        val end = t0 + 30 * 60_000L
        val ride = WearLinkWorkout(t0, end, WorkoutSport.BIKING.exerciseType, null, null, null)
        assertTrue(WorkoutStore(MetricStoreWorkoutRows(store)).finish(ride, end))
        store.setState(ActivityDetectionMonitor.OWN_END_KEY, end.toString())
        walk(end + 60_000L, 15)

        assertEquals(end + 60_000L, monitor.look()?.startMillis)
    }

    @Test
    fun `a look is due once a minute by the wall clock, and again after the clock was set back`() {
        assertTrue(monitor.due())
        now += 59_000L
        assertFalse(monitor.due())
        now += 1_000L
        assertTrue(monitor.due())
        now -= 3_600_000L
        assertTrue(monitor.due())
    }

    @Test
    fun `switched off, nothing is offered`() {
        settings = SETTINGS.copy(autoDetect = false)
        walk(t0 + 60_000L, 15)

        assertNull(monitor.look())
    }

    /** [minutes] of a raised heart rate with no steps from [from], six samples a minute, and now half a minute after the last. */
    private fun ride(from: Long, minutes: Int, bpm: Int = 140) {
        store.putAll(
            WearMetrics.HEART_RATE,
            List(minutes * 6) { WearLinkProtocol.HeartRateSample(from + it * 10_000L, bpm) },
        )
        now = from + minutes * 60_000L + 30_000L
    }

    private val withZones = SETTINGS.copy(maxHeartRate = 190, restingHeartRate = 60)

    @Test
    fun `a ride needs the phone's maximum heart rate, and is then offered once`() {
        ride(t0 + 60_000L, 15)
        assertNull("no maximum, no zones", monitor.look())

        settings = withZones
        val found = monitor.look()
        assertEquals(WorkoutSport.BIKING, found?.sport)
        assertEquals(t0 + 60_000L, found?.startMillis)
        now += 60_000L
        assertNull("offered once", monitor.look())
    }

    @Test
    fun `a maximum without a resting rate still gives zones for a ride`() {
        settings = SETTINGS.copy(maxHeartRate = 190)
        ride(t0 + 60_000L, 15)

        assertEquals(WorkoutSport.BIKING, monitor.look()?.sport)
    }

    @Test
    fun `a long unrecorded ride is not offered again an hour on, and a ride after a workout is read from its end`() {
        settings = withZones
        ride(t0 + 60_000L, 20)
        assertEquals(WorkoutSport.BIKING, monitor.look()?.sport)

        // The ride goes on for two hours more: still the one offered, not a new one from the window's edge.
        ride(t0 + 21 * 60_000L, 120)
        assertNull(monitor.look())
        now += 60 * 60_000L
        assertNull(monitor.look())
    }

    @Test
    fun `the last minutes of a ride, a long way back from the first, are read whole`() {
        settings = withZones
        // A hundred and fifty minutes at a sample every ten seconds: more rows than the old limit of 400.
        ride(t0 + 60_000L, 150)

        assertEquals(150, monitor.look()?.minutes)
    }

    @Test
    fun `the heart rate wakes the look while a workout it started runs, even with no zones`() {
        settings = SETTINGS.copy(autoStartWorkout = true)
        assertFalse("no zones, nothing started: the steps alone wake it", monitor.heartRateWakes())
        walk(t0 + 60_000L, 15)

        monitor.check()
        running = true

        // A wearer who sits down writes no step minute; the workout's heart rate must ask whether it ended.
        assertTrue(monitor.heartRateWakes())
        running = false
        now += 60_000L
        monitor.check()
        assertFalse("the workout is over and forgotten", monitor.heartRateWakes())
    }

    @Test
    fun `a run after a walk it started ends the walk where the run began, and the run is found next`() {
        settings = SETTINGS.copy(autoStartWorkout = true)
        walk(t0 + 60_000L, 12)
        monitor.check()
        running = true
        runningStart = t0 + 60_000L
        val runStart = now - 30_000L
        walk(runStart, 8, steps = 165)

        monitor.check()
        assertFalse("the walk is ended", monitor.heartRateWakes())
        now += 60_000L
        monitor.check()
        assertNull("the stop is still on its way", monitor.look())

        running = false
        runningStart = null
        walk(runStart, 10, steps = 165)
        val found = monitor.look()
        assertEquals(WorkoutSport.RUNNING, found?.sport)
        assertEquals(runStart, found?.startMillis)
    }

    @Test
    fun `a run already part of an offered walk is offered on its own`() {
        walk(t0 + 60_000L, 12)
        assertEquals(WorkoutSport.WALKING, monitor.look()?.sport)
        walk(now - 30_000L, 1)
        val runStart = now + 30_000L
        walk(runStart, 8, steps = 165)

        val found = monitor.look()

        assertEquals(WorkoutSport.RUNNING, found?.sport)
        assertEquals(runStart, found?.startMillis)
    }

    @Test
    fun `a run already offered is not offered again after a slower stretch`() {
        walk(t0 + 60_000L, 9, steps = 165)
        assertEquals(WorkoutSport.RUNNING, monitor.look()?.sport)
        walk(t0 + 10 * 60_000L, 2)
        walk(t0 + 12 * 60_000L, 8, steps = 165)

        assertNull(monitor.look())
    }

    private companion object {
        val SETTINGS = WatchPreferences(
            heartRateDay = HeartRateInterval.EVERY_10_SECONDS,
            heartRateSource = WearSettings.Source.RAW_SENSOR,
            hrvSource = WearSettings.Source.RAW_SENSOR,
            syncedSleepHold = true,
            skinTemperature = false,
            spo2AtNight = false,
        )
    }
}
