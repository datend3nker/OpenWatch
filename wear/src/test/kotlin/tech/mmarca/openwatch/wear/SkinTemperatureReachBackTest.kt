package tech.mmarca.openwatch.wear

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import tech.mmarca.openwatch.wear.sources.SpotSource
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkProtocol.SkinMinute

/**
 * A sleep hold [SleepHold] starts at night only after a quiet run of 10 minutes, which it judged
 * asleep. Recording all day, those minutes are already in the watch-only day series; the hold's
 * start moves them into the night series the phone pulls. No other start reaches back: bedtime
 * mode starts before sleep, a start by day may follow a still sit, and the phone cannot always cut
 * the minutes before sleep away (no sleep grant, or a night without a sleep session).
 */
@RunWith(AndroidJUnit4::class)
class SkinTemperatureReachBackTest {

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val store = MetricStore(context, name = null)
    private val minute = 60_000L

    /** A whole minute, so nothing here depends on when the test runs. */
    private val holdAt = 1_795_953_300_000L

    /** Where the night's quiet run began: its 10 minutes end at the hold's start. */
    private val quietRunStart = holdAt - SleepHold.Config().quietMinutes * minute

    @After
    fun tearDown() = store.close()

    private fun recorder(allDay: Boolean) =
        SkinTemperatureRecorder(store, SpotSource.absent(), DebugProtocol.off(), allDay = allDay, now = { holdAt })

    /** The day series' minutes from 40 minutes before the hold to the one before it. */
    private fun seedDay() = store.putAll(
        WearMetrics.SKIN_TEMPERATURE_DAY,
        (40 downTo 1).map { SkinMinute(holdAt - it * minute, 3400 + it, 2300) },
    )

    private fun times(metric: WearMetric<SkinMinute>) = store.since(metric, 0, 1_000).map { (holdAt - it.epochMillis) / minute }

    @Test
    fun `a hold started at night moves its quiet run into the night, and nothing before it`() {
        seedDay()
        val skin = recorder(allDay = true)

        skin.onHoldChange(holding = true, atMillis = holdAt, quietRunStart = quietRunStart)

        assertEquals((10L downTo 1L).toList(), times(WearMetrics.SKIN_TEMPERATURE))
        assertEquals((40L downTo 11L).toList(), times(WearMetrics.SKIN_TEMPERATURE_DAY))
        // Each minute keeps its own value.
        assertEquals(3410, store.since(WearMetrics.SKIN_TEMPERATURE, 0, 1).single().skin100)
    }

    @Test
    fun `a minute written after the start but from the quiet run goes to the night`() {
        val skin = recorder(allDay = true)
        skin.onHoldChange(holding = true, atMillis = holdAt, quietRunStart = quietRunStart)
        assertEquals(WearMetrics.SKIN_TEMPERATURE, SkinTemperatureRecorder.metricFor(holdAt - 5 * minute, allDay = true, holdsOf(skin)))
        assertEquals(WearMetrics.SKIN_TEMPERATURE_DAY, SkinTemperatureRecorder.metricFor(holdAt - 11 * minute, allDay = true, holdsOf(skin)))
    }

    @Test
    fun `bedtime mode's start or one by day reaches back nothing`() {
        // Among them the case a reach-back of its own would have made a "night" on the phone:
        // no sleep grant, a 6-minute hold at 16:00.
        seedDay()
        val skin = recorder(allDay = true)

        skin.onHoldChange(holding = true, atMillis = holdAt, quietRunStart = null)
        skin.onHoldChange(holding = false, atMillis = holdAt + 6 * minute)

        assertEquals(emptyList<Long>(), times(WearMetrics.SKIN_TEMPERATURE))
        assertEquals(40, times(WearMetrics.SKIN_TEMPERATURE_DAY).size)
        assertEquals(WearMetrics.SKIN_TEMPERATURE_DAY, SkinTemperatureRecorder.metricFor(holdAt - minute, allDay = true, holdsOf(skin)))
        assertEquals(WearMetrics.SKIN_TEMPERATURE, SkinTemperatureRecorder.metricFor(holdAt, allDay = true, holdsOf(skin)))
    }

    @Test
    fun `a hold's end reaches back nothing`() {
        val skin = recorder(allDay = true)
        skin.onHoldChange(holding = true, atMillis = holdAt - 120 * minute)
        skin.onHoldChange(holding = false, atMillis = holdAt)
        assertEquals(WearMetrics.SKIN_TEMPERATURE_DAY, SkinTemperatureRecorder.metricFor(holdAt, allDay = true, holdsOf(skin)))
        assertEquals(WearMetrics.SKIN_TEMPERATURE, SkinTemperatureRecorder.metricFor(holdAt - minute, allDay = true, holdsOf(skin)))
    }

    @Test
    fun `recording only in holds moves nothing`() {
        seedDay()
        recorder(allDay = false).onHoldChange(holding = true, atMillis = holdAt, quietRunStart = quietRunStart)
        assertEquals(emptyList<Long>(), times(WearMetrics.SKIN_TEMPERATURE))
        assertEquals(40, times(WearMetrics.SKIN_TEMPERATURE_DAY).size)
    }

    @Test
    fun `all-day switched on during a hold sends the rest of the hold to the night`() {
        val skin = recorder(allDay = false)
        skin.onHoldChange(holding = true, atMillis = holdAt, quietRunStart = quietRunStart)
        skin.apply(skinPlan(allDay = true))
        assertEquals(WearMetrics.SKIN_TEMPERATURE, SkinTemperatureRecorder.metricFor(holdAt + 30 * minute, allDay = true, holdsOf(skin)))
    }

    @Test
    fun `a hold that ends while all-day is off is closed, and the next one opens`() {
        val skin = recorder(allDay = true)
        skin.onHoldChange(holding = true, atMillis = holdAt)
        skin.apply(skinPlan(allDay = false))
        skin.onHoldChange(holding = false, atMillis = holdAt + 60 * minute)
        skin.apply(skinPlan(allDay = true))
        assertEquals(WearMetrics.SKIN_TEMPERATURE_DAY, SkinTemperatureRecorder.metricFor(holdAt + 120 * minute, allDay = true, holdsOf(skin)))

        skin.onHoldChange(holding = true, atMillis = holdAt + 600 * minute)
        assertEquals(WearMetrics.SKIN_TEMPERATURE, SkinTemperatureRecorder.metricFor(holdAt + 601 * minute, allDay = true, holdsOf(skin)))
    }

    private fun holdsOf(recorder: SkinTemperatureRecorder): SkinHoldWindows = recorder.holdWindows
}

/** A plan with skin recording on and all-day as given; the rest doesn't matter to the skin recorder. */
internal fun skinPlan(allDay: Boolean, skin: Boolean = true) = RecorderPlan.Plan(
    heartRate = HeartRateInterval.EVERY_10_SECONDS,
    heartRateSource = MeasurementSource.RAW_SENSOR,
    heartRateLive = false,
    steps = true,
    sleepMinutes = true,
    ascent = true,
    nightHrv = false,
    skinTemperature = skin,
    skinAllDay = allDay,
    spo2 = false,
)
