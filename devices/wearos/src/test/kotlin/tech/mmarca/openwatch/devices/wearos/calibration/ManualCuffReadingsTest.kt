package tech.mmarca.openwatch.devices.wearos.calibration

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.openwatch.data.repository.contract.CuffReadingSource
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.data.repository.contract.PulseWaveWindowSource
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** Synthetic readings and windows only. */
class ManualCuffReadingsTest {

    private val minute = 60_000L
    private val t0 = 1_700_000_000_000L
    private var now = t0 + 60 * minute
    private val prefs = FakeSharedPreferences()
    private val store = ManualCuffReadings(prefs, { now })

    private fun reading(at: Long, sys: Int = 122, dia: Int = 78, pulse: Int = 66) = CuffReading(at, sys, dia, pulse)
    private fun window(start: Long, onDemand: Boolean = false) =
        WearLinkPulseWave(start, 24, 26, 87, 812, 1960, 3400, -640, -310, 42, onDemand)

    @Test
    fun `a reading survives a restart of the store`() {
        assertEquals(ManualCuffAdd.Kept(), store.add(reading(t0, pulse = CuffReadingSource.NO_PULSE)))
        val again = ManualCuffReadings(prefs, { now })
        assertEquals(listOf(reading(t0, pulse = CuffReadingSource.NO_PULSE)), again.all())
    }

    @Test
    fun `the readings come oldest first whatever the order of entry`() = runBlocking {
        store.add(reading(t0 + 20 * minute))
        store.add(reading(t0))
        store.add(reading(t0 + 10 * minute))
        assertEquals(listOf(t0, t0 + 10 * minute, t0 + 20 * minute), store.readings().map { it.atMillis })
    }

    @Test
    fun `values outside what a cuff gives are refused and not kept`() {
        val cases = mapOf(
            reading(t0, sys = 69) to ManualCuffProblem.SYSTOLIC_RANGE,
            reading(t0, sys = 261) to ManualCuffProblem.SYSTOLIC_RANGE,
            reading(t0, dia = 39) to ManualCuffProblem.DIASTOLIC_RANGE,
            reading(t0, sys = 150, dia = 151) to ManualCuffProblem.DIASTOLIC_RANGE,
            reading(t0, sys = 80, dia = 80) to ManualCuffProblem.ORDER,
            reading(t0, pulse = 29) to ManualCuffProblem.PULSE_RANGE,
            reading(t0, pulse = 221) to ManualCuffProblem.PULSE_RANGE,
            reading(now + 1) to ManualCuffProblem.FUTURE,
        )
        for ((r, problem) in cases) assertEquals(ManualCuffAdd.Refused(problem), store.add(r))
        assertTrue(store.all().isEmpty())
    }

    @Test
    fun `the limits themselves and a missing pulse are accepted`() {
        assertNull(store.check(reading(t0, sys = 70, dia = 40, pulse = 30)))
        assertNull(store.check(reading(now, sys = 260, dia = 150, pulse = 220)))
        assertNull(store.check(reading(t0, pulse = CuffReadingSource.NO_PULSE)))
    }

    @Test
    fun `a second reading within a minute replaces the first`() {
        store.add(reading(t0, sys = 120))
        assertTrue(store.hasNear(t0 + 59_000))
        assertEquals(ManualCuffAdd.Kept(listOf(t0)), store.add(reading(t0 + 59_000, sys = 130)))
        assertEquals(listOf(130), store.all().map { it.systolicMmHg })
        assertEquals(ManualCuffAdd.Kept(), store.add(reading(t0 + 5 * minute)))
        assertEquals(2, store.all().size)
    }

    @Test
    fun `a removed reading is gone`() {
        store.add(reading(t0))
        store.add(reading(t0 + 5 * minute))
        store.remove(t0)
        assertEquals(listOf(t0 + 5 * minute), store.all().map { it.atMillis })
    }

    @Test
    fun `a damaged line is skipped, not fatal`() {
        prefs.edit().putString("readings", "garbage\n${ManualCuffReadings.encode(reading(t0))}\n1,2").apply()
        assertEquals(listOf(reading(t0)), store.all())
    }

    private fun pairsOver(windows: List<WearLinkPulseWave>, vararg others: CuffReadingSource) = BpCalibrationPairs(
        cuffs = setOf(store) + others,
        windows = PulseWaveWindowSource { _, since -> windows.filter { it.epochMillis >= since } },
        state = FakeDeviceStateRepository(),
        clock = { now },
    )

    @Test
    fun `a manual reading pairs with a window within fifteen minutes and not beyond`() = runBlocking {
        store.add(reading(t0))
        val near = pairsOver(listOf(window(t0 - 12 * minute)))
        assertEquals(1, near.refresh("w").size)
        assertEquals(1, near.pairs("w").count { it.pair.distanceMillis <= 15 * minute })

        val none = pairsOver(listOf(window(t0 - 45 * minute)))
        assertTrue(none.refresh("w").isEmpty())
    }

    @Test
    fun `a typed reading of 160 systolic or more is kept but not counted`() = runBlocking {
        assertEquals(ManualCuffAdd.Kept(), store.add(reading(t0, sys = 160, dia = 90)))
        assertEquals(ManualCuffAdd.Kept(), store.add(reading(t0 + 5 * minute, sys = 70, dia = 40)))
        assertEquals(ManualCuffAdd.Kept(), store.add(reading(t0 + 10 * minute, sys = 159, dia = 90)))
        assertEquals(3, store.all().size)
        val pairs = pairsOver(listOf(window(t0 - minute), window(t0 + 4 * minute), window(t0 + 9 * minute)))
        pairs.refresh("w")
        assertEquals(listOf(false, true, true), pairs.pairs("w").map { it.counts })
        assertEquals(2, pairs.estimateStatus("w").validPairs)
    }

    @Test
    fun `a reading without a pulse takes the window's rate`() = runBlocking {
        store.add(reading(t0, pulse = CuffReadingSource.NO_PULSE))
        val pairs = pairsOver(listOf(window(t0)))
        // The window's 812 ms between peaks is 73 beats a minute.
        assertEquals(73, pairs.refresh("w").single().pair.cuff.pulseBpm)
    }

    @Test
    fun `manual readings merge with a monitor's and a forgotten pair is made again only if the reading is`() = runBlocking {
        val monitor = CuffReadingSource { listOf(reading(t0 + 30 * minute, sys = 133)) }
        store.add(reading(t0))
        val pairs = pairsOver(listOf(window(t0), window(t0 + 30 * minute)), monitor)
        assertEquals(listOf(t0, t0 + 30 * minute), pairs.refresh("w").map { it.pair.cuff.atMillis })
        store.remove(t0)
        pairs.forget("w", t0)
        assertEquals(listOf(t0 + 30 * minute), pairs.refresh("w").map { it.pair.cuff.atMillis })
    }
}
