package tech.mmarca.openwatch.devices.wearos.calibration

import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tech.mmarca.healthcalculations.signal.CuffEstimateStatus
import tech.mmarca.healthcalculations.signal.CuffEstimateValidation
import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.openwatch.data.repository.contract.CuffReadingSource
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.data.repository.contract.PulseWaveWindowSource
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** Synthetic cuff readings and windows only. */
class BpCalibrationPairsTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private val t0 = 1_700_000_000_000L

    private var cuffs = emptyList<CuffReading>()
    private var windows = emptyList<WearLinkPulseWave>()
    private var now = t0
    private val state = FakeDeviceStateRepository()
    private val pairs = BpCalibrationPairs(
        cuffs = setOf(CuffReadingSource { cuffs }),
        windows = PulseWaveWindowSource { _, since -> windows.filter { it.epochMillis >= since } },
        state = state,
        clock = { now },
    )

    private fun cuff(at: Long, sys: Int = 120, dia: Int = 80) = CuffReading(at, sys, dia, 64)
    private fun window(start: Long, onDemand: Boolean = false) =
        WearLinkPulseWave(start, 24, 26, 87, 812, 1960, 3400, -640, -310, 42, onDemand)

    @Test
    fun `a cuff reading is paired with the window beside it, once`() = runBlocking {
        cuffs = listOf(cuff(t0))
        windows = listOf(window(t0 - 4 * minute), window(t0 - 40 * minute))
        val first = pairs.refresh("w")
        assertEquals(1, first.size)
        assertEquals(t0 - 4 * minute, first.single().features.epochMillis)
        assertEquals(first, pairs.refresh("w"))
    }

    @Test
    fun `a reading without a window waits for it`() = runBlocking {
        cuffs = listOf(cuff(t0))
        assertTrue(pairs.refresh("w").isEmpty())
        windows = listOf(window(t0 + 3 * minute, onDemand = true))
        assertTrue(pairs.refresh("w").single().features.onDemand)
    }

    @Test
    fun `a pair outlives its window`() = runBlocking {
        cuffs = listOf(cuff(t0))
        windows = listOf(window(t0))
        pairs.refresh("w")
        windows = emptyList()
        assertEquals(1, pairs.refresh("w").size)
        assertEquals(1, pairs.status("w").pairs)
    }

    @Test
    fun `three pairs are a calibration valid thirty days from the newest`() = runBlocking {
        val times = listOf(t0, t0 + 2 * day, t0 + 5 * day)
        cuffs = times.map { cuff(it) }
        windows = times.map { window(it) }
        pairs.refresh("w")
        now = t0 + 6 * day
        val status = pairs.status("w")
        assertTrue(status.complete)
        assertEquals(t0 + 35 * day, status.validUntilMillis)
        assertFalse(status.expired)
    }

    @Test
    fun `a pair of another watch is not counted`() = runBlocking {
        cuffs = listOf(cuff(t0))
        windows = listOf(window(t0))
        pairs.refresh("w")
        assertEquals(0, pairs.status("other").pairs)
    }

    @Test
    fun `the pair keeps the features the window had`() {
        val p = BpCalibrationPairs.decode(BpCalibrationPairs.encode(BpCalibrationPair(
            tech.mmarca.healthcalculations.signal.CuffPulseWavePair(cuff(t0, 131, 84), tech.mmarca.healthcalculations.signal.PulseWaveSlot(t0, true), 90_000),
            window(t0, true),
        )))!!
        assertEquals(131, p.pair.cuff.systolicMmHg)
        assertEquals(window(t0, true), p.features)
    }

    @Test
    fun `the csv has the hour and no date, and only in a debug build`() = runBlocking {
        cuffs = listOf(cuff(t0, 128, 82))
        windows = listOf(window(t0 - minute))
        val all = pairs.refresh("w")
        val file = File(folder.root, "bp-pairs.csv")
        BpPairsCsv(file, { false }, { ZoneId.of("UTC") }).write(all)
        assertFalse(file.exists())
        BpPairsCsv(file, { true }, { ZoneId.of("UTC") }).write(all)
        val lines = file.readLines()
        assertEquals(BpPairsCsv.HEADER, lines[0])
        // 1_700_000_000 s is 22:13 UTC.
        assertEquals("22,0,0,24,26,87,812,1960,3400,-640,-310,42,128,82,64", lines[1])
        assertFalse(lines.joinToString().contains("1700000"))
        BpPairsCsv(file, { false }, { ZoneId.of("UTC") }).write(all)
        assertFalse("a release build removes the file", file.exists())
    }

    @Test
    fun `few pairs are not enough for an estimate and the status holds counts only`() = runBlocking {
        cuffs = listOf(cuff(t0), cuff(t0 + day))
        windows = listOf(window(t0 - 4 * minute), window(t0 + day - 4 * minute))
        pairs.refresh("w")
        val status = pairs.estimateStatus("w", ZoneId.of("UTC"))
        assertEquals(CuffEstimateStatus.NOT_ENOUGH_PAIRS, status.status)
        assertEquals(2, status.pairs)
        assertEquals(2, status.validPairs)
        assertEquals(CuffEstimateValidation.MIN_PAIRS, status.requiredPairs)
    }

    @Test
    fun `a cuff systolic of 160 or more, or 60 or less, is kept but never counted`() = runBlocking {
        val systolics = listOf(60, 61, 159, 160, 185)
        cuffs = systolics.mapIndexed { i, sys -> cuff(t0 + i * day, sys, 40) }
        windows = systolics.indices.map { window(t0 + it * day - 4 * minute) }
        val all = pairs.refresh("w")
        assertEquals(systolics.size, all.size)
        assertEquals(listOf(false, true, true, false, false), all.map { it.inRange })
        assertEquals(2, pairs.status("w").pairs)
        val status = pairs.estimateStatus("w", ZoneId.of("UTC"))
        assertEquals(2, status.pairs)
        assertEquals(2, status.validPairs)
        assertEquals(0, status.lowConfidencePairs)
    }

    @Test
    fun `the counted systolic range is open at both ends`() {
        assertFalse(isCountedSystolic(60))
        assertTrue(isCountedSystolic(61))
        assertTrue(isCountedSystolic(159))
        assertFalse(isCountedSystolic(160))
    }

    @Test
    fun `a window with too few beats does not count as a usable pair`() = runBlocking {
        cuffs = listOf(cuff(t0))
        windows = listOf(WearLinkPulseWave(t0 - 4 * minute, 5, 26, 87, 812, 1960, 3400, -640, -310, 42, false))
        pairs.refresh("w")
        val status = pairs.estimateStatus("w", ZoneId.of("UTC"))
        assertEquals(1, status.pairs)
        assertEquals(0, status.validPairs)
    }

    @Test
    fun `a window of low confidence is kept with its percent but not counted`() = runBlocking {
        val times = listOf(t0, t0 + day, t0 + 2 * day)
        cuffs = times.map { cuff(it) }
        windows = listOf(window(t0), window(t0 + day), WearLinkPulseWave(t0 + 2 * day, 24, 26, 43, 812, 1960, 3400, -640, -310, 42, false))
        val kept = pairs.refresh("w")
        assertEquals(listOf(87, 87, 43), kept.map { it.confidencePercent })
        assertEquals(listOf(true, true, false), kept.map { it.isGood })
        now = t0 + 3 * day
        assertEquals(2, pairs.status("w").pairs)
        assertFalse(pairs.status("w").complete)
        val estimate = pairs.estimateStatus("w", ZoneId.of("UTC"))
        assertEquals(3, estimate.pairs)
        assertEquals(2, estimate.validPairs)
        assertEquals(1, estimate.lowConfidencePairs)
    }

    private fun weak(start: Long) = WearLinkPulseWave(start, 24, 26, 43, 812, 1960, 3400, -640, -310, 42, false)

    @Test
    fun `a cuff reading with only a weak window takes the good one that comes later`() = runBlocking {
        cuffs = listOf(cuff(t0))
        windows = listOf(weak(t0 - 4 * minute))
        assertEquals(listOf(false), pairs.refresh("w").map { it.isGood })
        windows = windows + window(t0 - 8 * minute)
        val kept = pairs.refresh("w")
        assertEquals(1, kept.size)
        assertEquals(true, kept.single().isGood)
        assertEquals(t0 - 8 * minute, kept.single().features.epochMillis)
    }

    @Test
    fun `a good window is taken before a nearer weak one`() = runBlocking {
        cuffs = listOf(cuff(t0))
        windows = listOf(weak(t0 - 4 * minute), window(t0 - 20 * minute))
        val kept = pairs.refresh("w")
        assertEquals(listOf(87), kept.map { it.confidencePercent })
    }
}
