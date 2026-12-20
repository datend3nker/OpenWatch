package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.core.SkiMinute
import tech.mmarca.openwatch.devices.core.SkiMinuteStore
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/** The minutes of a ski workout, and only those, are kept for OpenLink (synthetic values throughout). */
class WearOsSkiMinutesTest {

    private val t0 = 1_800_000_000_000L - 1_800_000_000_000L % 60_000L
    private val store = SkiMinuteStore(FakeSharedPreferences())
    private var paired = true
    private val asked = mutableListOf<String>()

    /** The watch's whole day: a minute every 60 s for 100 minutes, 1 m of ascent and 7 steps each (pages of 30). */
    private val day = (0 until 100)
    private val nodePort = object : WearOsNodePort {
        override suspend fun checkStatus(targetAddress: String?, targetName: String?) = WearOsCompanionStatus()

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T : Any> pullSeries(targetAddress: String?, targetName: String?, series: WearSeries<T>, cursor: String): WearOsSeriesPage<T>? {
            if (!paired) return null
            asked += series.key
            val at = if (cursor.startsWith("s.")) cursor.removePrefix("s.").toInt() else 0
            val lines = day.drop(at * 30).take(30).map { n ->
                val minuteAt = t0 + n * 60_000L
                if (series.key == WearLinkProtocol.CAP_ASCENT) {
                    WearLinkProtocol.formatAscentMinute(WearLinkProtocol.AscentMinute(minuteAt, 10))
                } else {
                    WearLinkProtocol.formatStepMinute(WearLinkProtocol.StepMinute(minuteAt, 7))
                }
            }
            return WearOsSeriesPage(lines.mapNotNull(series.parse), "s.${at + 1}", hasMore = (at + 1) * 30 < day.count()) as WearOsSeriesPage<T>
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
    private val skiMinutes = WearOsSkiMinutes(store, reader)

    private fun workout(type: Int, fromMinute: Int, toMinute: Int, startOffsetMillis: Long = 0L) = WearOsWorkout(
        start = Instant.ofEpochMilli(t0 + fromMinute * 60_000L + startOffsetMillis),
        end = Instant.ofEpochMilli(t0 + toMinute * 60_000L),
        exerciseType = type, steps = null, distanceMetres = null, ascentMetres = null, pauses = emptyList(), route = emptyList(),
    )

    @Test
    fun `a ski workout keeps the minutes inside its window, from the minute it began in, over page borders`() = runTest {
        skiMinutes.keep(WATCH, workout(61, 28, 33, startOffsetMillis = 20_000L))

        assertEquals((28 until 33).map { SkiMinute(t0 + it * 60_000L, 1.0, 7) }, store.minutes.value)
    }

    @Test
    fun `a cross-country workout shares the skiing type and publishes nothing`() = runTest {
        for (id in listOf("xc_classic", "xc_skating")) skiMinutes.keep(WATCH, workout(61, 10, 20).copy(sportId = id))
        assertEquals(emptyList<SkiMinute>(), store.minutes.value)
        assertEquals(emptyList<String>(), asked)

        skiMinutes.keep(WATCH, workout(61, 10, 12).copy(sportId = "61"))
        assertEquals(2, store.minutes.value.size)
    }

    @Test
    fun `a snowboard workout counts too, and the same workout again changes nothing`() = runTest {
        skiMinutes.keep(WATCH, workout(62, 10, 12))
        val first = store.minutes.value
        skiMinutes.keep(WATCH, workout(62, 10, 12))

        assertEquals(2, first.size)
        assertEquals(first, store.minutes.value)
    }

    @Test
    fun `another sport keeps nothing and does not even ask the watch`() = runTest {
        skiMinutes.keep(WATCH, workout(56, 10, 40))
        skiMinutes.keep(WATCH, workout(8, 10, 40))

        assertEquals(emptyList<SkiMinute>(), store.minutes.value)
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun `a watch that does not answer keeps nothing`() = runTest {
        paired = false
        skiMinutes.keep(WATCH, workout(61, 10, 40))

        assertEquals(emptyList<SkiMinute>(), store.minutes.value)
    }

    private companion object {
        val WATCH = BleSensorDevice(
            id = "watch-1",
            displayName = "Test watch",
            address = "AA:BB:CC:DD:EE:FF",
            bluetoothName = "Test watch",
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
