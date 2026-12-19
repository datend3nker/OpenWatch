package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.data.repository.contract.WearOsRunDynamicsRepository
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSample
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSamples
import tech.mmarca.openwatch.wearlink.WearLinkDynamics
import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute
import tech.mmarca.openwatch.wearlink.WearLinkEcg
import tech.mmarca.openwatch.wearlink.WearLinkProtocol
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave
import tech.mmarca.openwatch.wearlink.WearLinkPulseWaves
import tech.mmarca.openwatch.wearlink.WearLinkSince

/** A series no Health Connect type holds into the phone's database: page by page, the cursor after each stored page. */
class WearOsKeptSeriesSyncTest {

    private val t0 = 1_796_138_177_074L
    private val cursors = WearOsSyncCursorStore(FakeDeviceStateRepository())
    private val stored = mutableListOf<Pair<String, List<WearLinkDynamicsMinute>>>()
    private var failStore = false
    private val repository = WearOsRunDynamicsRepository { device, minutes ->
        check(!failStore) { "disk full" }
        stored += device to minutes
    }
    private val sync = WearOsKeptSeriesSync(WearOsSeries.RUN_DYNAMICS, cursors, repository::store)

    /** The watch's `rd` lines in pages, each page ending with the cursor `s.<page>`; what each pull asked with. */
    private val pages = mutableListOf<List<String>>()
    private var key = WearLinkProtocol.CAP_RUN_DYNAMICS
    private val asked = mutableListOf<String>()
    private var paired = true

    private val nodePort = object : WearOsNodePort {
        override suspend fun checkStatus(targetAddress: String?, targetName: String?) = WearOsCompanionStatus()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T : Any> pullSeries(targetAddress: String?, targetName: String?, series: WearSeries<T>, cursor: String): WearOsSeriesPage<T>? {
            check(series.key == key)
            if (!paired) return null
            asked += cursor
            val at = if (cursor.startsWith("s.")) cursor.removePrefix("s.").toInt() else 0
            val lines = pages.getOrElse(at) { emptyList() }
            val next = if (lines.isEmpty()) cursor else "s.${at + 1}"
            return WearOsSeriesPage(lines.mapNotNull(series.parse), next, hasMore = at + 1 < pages.size) as WearOsSeriesPage<T>
        }

        override suspend fun liveHeartRate(targetAddress: String?, targetName: String?, onSample: (WearOsHeartRateSample) -> Unit) = false
        override suspend fun pullWatchSettings(targetAddress: String?, targetName: String?): Map<String, String>? = null
        override suspend fun setWatchSetting(targetAddress: String?, targetName: String?, key: String, value: String) = false
        override suspend fun pullWorkouts(targetAddress: String?, targetName: String?, since: Instant): WearOsWorkoutPage? = null
        override suspend fun notifyPhoneActive(targetAddress: String?, targetName: String?, at: Instant) = false
        override suspend fun pushDays(targetAddress: String?, targetName: String?, days: List<tech.mmarca.openwatch.wearlink.DaySummary>) = false
        override suspend fun pushNotifications(targetAddress: String?, targetName: String?, batch: WearOsNotificationBatch) = false
    }

    private val reader = WearOsSeriesReader(
        nodePort,
        object : WearOsLinkRetry {
            override suspend fun <T> run(pull: suspend () -> T): T = pull()
        },
    )

    private fun minute(n: Int) = WearLinkDynamicsMinute(
        epochMillis = t0 + n * 60_000L, workoutStartMillis = t0, steps = 150, cadence10 = 1_495, stepCv10 = 31,
        contact10 = 2_440, flight10 = 1_570, impact100 = 523, swing10 = 450, tilt10 = -120,
        impactAsymmetry10 = 42, contactAsymmetry10 = null,
    )

    @Test
    fun `the first pull asks for everything, and each page is stored before the cursor moves`() = runTest {
        pages += listOf(WearLinkDynamics.format(minute(0)), WearLinkDynamics.format(minute(1)))
        pages += listOf(WearLinkDynamics.format(minute(2)), "RD broken")

        assertEquals(3, sync.sync(WATCH, reader))

        assertEquals(listOf(WearLinkSince.afterTime(0), "s.1"), asked)
        assertEquals(listOf(listOf(minute(0), minute(1)), listOf(minute(2))), stored.map { it.second })
        assertEquals(setOf("watch-1"), stored.map { it.first }.toSet())
        assertEquals("s.2", cursors.seriesCursor(WATCH.id, WearLinkProtocol.CAP_RUN_DYNAMICS))
    }

    @Test
    fun `a page that cannot be stored leaves the cursor where it was`() = runTest {
        pages += listOf(WearLinkDynamics.format(minute(0)))
        failStore = true

        runCatching { sync.sync(WATCH, reader) }

        assertNull(cursors.seriesCursor(WATCH.id, WearLinkProtocol.CAP_RUN_DYNAMICS))
    }

    @Test
    fun `the pulse-wave windows are kept as the link carries them, and a line that cannot be read is dropped`() = runTest {
        val window = WearLinkPulseWave(t0, 24, 26, 87, 812, 1_960, 3_400, -640, -310, 42)
        val kept = mutableListOf<WearLinkPulseWave>()
        key = WearLinkProtocol.CAP_PULSE_WAVE
        pages += listOf(WearLinkPulseWaves.format(window), "PW broken")

        assertEquals(1, WearOsKeptSeriesSync(WearOsSeries.PULSE_WAVE, cursors) { _, values -> kept.addAll(values) }.sync(WATCH, reader))

        assertEquals(listOf(window), kept)
    }

    @Test
    fun `the watch's alarm samples are kept as the link carries them, and a line that cannot be read is dropped`() = runTest {
        val kept = mutableListOf<WearLinkAlarmSample>()
        key = WearLinkProtocol.CAP_ALARM_SAMPLES
        val set = WearLinkAlarmSample(t0, t0 + 3_600_000L)
        val none = WearLinkAlarmSample(t0 + 60_000L, null)
        pages += listOf(WearLinkAlarmSamples.format(set), "AL broken", WearLinkAlarmSamples.format(none))

        assertEquals(2, WearOsKeptSeriesSync(WearOsSeries.ALARM_SAMPLES, cursors) { _, values -> kept.addAll(values) }.sync(WATCH, reader))

        assertEquals(listOf(set, none), kept)
    }

    @Test
    fun `an ECG's trace and recording are kept as the link carries them`() = runTest {
        val (recording, chunks) = WearLinkEcg.of(t0, 500, FloatArray(250) { it / 100f }, null)
        val kept = mutableListOf<Any>()
        key = WearLinkProtocol.CAP_ECG_TRACE
        pages += chunks.map(WearLinkEcg::format)
        assertEquals(2, WearOsKeptSeriesSync(WearOsSeries.ECG_TRACE, cursors) { _, values -> kept.addAll(values) }.sync(WATCH, reader))

        key = WearLinkProtocol.CAP_ECG
        pages.clear()
        pages += listOf(WearLinkEcg.format(recording))
        assertEquals(1, WearOsKeptSeriesSync(WearOsSeries.ECG, cursors) { _, values -> kept.addAll(values) }.sync(WATCH, reader))

        assertEquals(chunks + recording, kept)
    }

    @Test
    fun `a watch that does not answer stores nothing`() = runTest {
        paired = false

        assertNull(sync.sync(WATCH, reader))
        assertEquals(emptyList<Any>(), stored)
    }

    private companion object {
        val WATCH = BleSensorDevice(
            id = "watch-1",
            displayName = "Galaxy Watch8",
            address = "AA:BB:CC:DD:EE:FF",
            bluetoothName = "Galaxy Watch8 (89FZ)",
            capabilities = emptySet(),
            enabled = true,
            wheelCircumferenceMm = null,
            addedAt = Instant.parse("2026-01-01T00:00:00Z"),
            kind = BleDeviceKind.WATCH,
            integration = DeviceIntegration.WEAROS,
            idSalt = "salt",
        )
    }
}
