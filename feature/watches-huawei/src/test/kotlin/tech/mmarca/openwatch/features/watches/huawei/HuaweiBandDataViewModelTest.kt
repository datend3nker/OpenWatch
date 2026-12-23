package tech.mmarca.openwatch.features.watches.huawei

import android.app.Application
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.data.repository.contract.HuaweiWellnessRepository
import tech.mmarca.openwatch.domain.model.HuaweiWellnessMetric
import tech.mmarca.openwatch.domain.model.HuaweiWellnessSample
import tech.mmarca.openwatch.domain.preferences.UnitSystem
import tech.mmarca.openwatch.navigation.HuaweiBandData
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule

/** The band data screen: the newest stress with today's in brief, the newest night's figures, the newest mood. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HuaweiBandDataViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val zone = ZoneId.of("Europe/Madrid")
    private val clock = Clock.fixed(Instant.parse("2026-12-18T17:00:00Z"), zone)

    private class Table(val rows: List<Pair<String, HuaweiWellnessSample>>) : HuaweiWellnessRepository {
        override suspend fun upsert(deviceId: String, samples: List<HuaweiWellnessSample>) = Unit

        override suspend fun samplesBetween(deviceId: String, metric: HuaweiWellnessMetric, from: Instant, to: Instant) =
            rows.filter { (id, sample) -> id == deviceId && sample.metric == metric && sample.start >= from && sample.start < to }.map { it.second }

        override suspend fun latest(deviceId: String, metric: HuaweiWellnessMetric) =
            rows.filter { (id, sample) -> id == deviceId && sample.metric == metric }.maxByOrNull { it.second.start }?.second
    }

    private fun sample(metric: HuaweiWellnessMetric, at: String, value: Long, minutes: Long = 30) =
        "band" to HuaweiWellnessSample(metric, Instant.parse(at), Instant.parse(at).plusSeconds(minutes * 60), value)

    private fun viewModel(rows: List<Pair<String, HuaweiWellnessSample>>, units: UnitSystem = UnitSystem.METRIC) = HuaweiBandDataViewModel(
        routeHandle(HuaweiBandData("band")),
        Table(rows),
        mainDispatcherRule.dispatcherProvider,
        clock,
    ) { units }

    @Test
    fun `a band that measured nothing shows nothing`() = runTest {
        val state = viewModel(emptyList()).uiState.value

        assertTrue(state.isEmpty)
        assertNull(state.error)
    }

    @Test
    fun `the newest stress reading, and today's in brief`() = runTest {
        val state = viewModel(
            listOf(
                sample(HuaweiWellnessMetric.STRESS, "2026-12-17T20:00:00Z", 90),
                sample(HuaweiWellnessMetric.STRESS, "2026-12-18T09:00:00Z", 30),
                sample(HuaweiWellnessMetric.STRESS, "2026-12-18T15:00:00Z", 50),
                sample(HuaweiWellnessMetric.STRESS_LEVEL, "2026-12-18T15:00:00Z", 2),
            ),
        ).uiState.value

        val stress = state.stress!!
        assertEquals(50L, stress.latest)
        assertEquals(2L, stress.latestLevel)
        assertEquals(2, stress.todayCount)
        assertEquals(40L, stress.todayAverage)
        assertEquals(50L, stress.todayHighest)
    }

    @Test
    fun `the newest night's figures, the newest mood and the newest check of the rhythm`() = runTest {
        val state = viewModel(
            listOf(
                sample(HuaweiWellnessMetric.SLEEP_SCORE, "2026-12-16T22:00:00Z", 60, minutes = 480),
                sample(HuaweiWellnessMetric.SLEEP_SCORE, "2026-12-17T22:00:00Z", 82, minutes = 480),
                sample(HuaweiWellnessMetric.SLEEP_EFFICIENCY, "2026-12-17T22:00:00Z", 91, minutes = 480),
                sample(HuaweiWellnessMetric.SLEEP_APNEA, "2026-12-17T22:00:00Z", 1, minutes = 480),
                sample(HuaweiWellnessMetric.EMOTION, "2026-12-18T12:00:00Z", 3),
                sample(HuaweiWellnessMetric.ARRHYTHMIA, "2026-12-18T09:00:00Z", 2),
                sample(HuaweiWellnessMetric.ARRHYTHMIA, "2026-12-18T13:00:00Z", 1),
            ),
        ).uiState.value

        val night = state.night!!
        assertEquals(82L, night.score)
        assertEquals(91L, night.efficiency)
        assertEquals(1L, night.apneaRisk)
        assertNull(night.wakeCount)
        assertEquals(3L, state.mood!!.state)
        assertEquals(1L, state.rhythm!!.finding)
    }

    @Test
    fun `the newest altitude, today's lowest and highest, and the units to show them in`() = runTest {
        val rows = listOf(
            sample(HuaweiWellnessMetric.ALTITUDE, "2026-12-17T20:00:00Z", 90_000, minutes = 0),
            sample(HuaweiWellnessMetric.ALTITUDE, "2026-12-18T09:00:00Z", 65_725, minutes = 0),
            sample(HuaweiWellnessMetric.ALTITUDE, "2026-12-18T12:00:00Z", 71_040, minutes = 0),
            sample(HuaweiWellnessMetric.ALTITUDE, "2026-12-18T15:00:00Z", 66_150, minutes = 0),
        )

        val altitude = viewModel(rows).uiState.value.altitude!!

        assertEquals(66_150L, altitude.latestCentimetres)
        assertEquals(Instant.parse("2026-12-18T15:00:00Z"), altitude.at)
        assertEquals(3, altitude.todayCount)
        assertEquals(65_725L, altitude.todayLowest)
        assertEquals(71_040L, altitude.todayHighest)
        assertEquals(false, altitude.imperial)
        assertTrue(viewModel(rows, UnitSystem.IMPERIAL).uiState.value.altitude!!.imperial)
    }
}
