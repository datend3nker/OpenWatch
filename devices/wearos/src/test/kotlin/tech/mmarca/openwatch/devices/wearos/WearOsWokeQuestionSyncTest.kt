package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.devices.alarm.AlarmClockSample
import tech.mmarca.openwatch.devices.core.woke.WokeQuestionStore
import tech.mmarca.openwatch.domain.model.BleDeviceKind
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration
import tech.mmarca.openwatch.wearlink.WearLinkWokeQuestion

class WearOsWokeQuestionSyncTest {
    private val wake = Instant.parse("2030-01-10T06:30:00Z")
    private val now = wake.plusSeconds(3600)
    private val store = WokeQuestionStore(null)
    private var looks = emptyList<AlarmClockSample>()
    private val pushed = mutableListOf<List<Long>>()
    private var pushFails = false

    private val nodePort = object : WearOsNodePort {
        override suspend fun checkStatus(targetAddress: String?, targetName: String?) = WearOsCompanionStatus()
        override suspend fun <T : Any> pullSeries(targetAddress: String?, targetName: String?, series: WearSeries<T>, cursor: String): WearOsSeriesPage<T>? = null
        override suspend fun liveHeartRate(targetAddress: String?, targetName: String?, onSample: (WearOsHeartRateSample) -> Unit) = false
        override suspend fun pullWatchSettings(targetAddress: String?, targetName: String?): Map<String, String>? = null
        override suspend fun setWatchSetting(targetAddress: String?, targetName: String?, key: String, value: String) = false
        override suspend fun pullWorkouts(targetAddress: String?, targetName: String?, since: Instant): WearOsWorkoutPage? = null
        override suspend fun notifyPhoneActive(targetAddress: String?, targetName: String?, at: Instant) = false
        override suspend fun pushDays(targetAddress: String?, targetName: String?, days: List<tech.mmarca.openwatch.wearlink.DaySummary>) = false
        override suspend fun pushNotifications(targetAddress: String?, targetName: String?, batch: WearOsNotificationBatch) = false
        override suspend fun pushWokeAnswered(targetAddress: String?, targetName: String?, days: List<Long>): Boolean {
            if (pushFails) error("link down")
            pushed += days
            return true
        }
    }

    private val retry = object : WearOsLinkRetry {
        override suspend fun <T> run(pull: suspend () -> T): T = pull()
    }
    private val sync = WearOsWokeQuestionSync(nodePort, store, { looks }, { ZoneOffset.UTC }, { now })

    @Test fun `a night's wake-up becomes an open question`() {
        sync.note(wake)
        assertEquals(1, store.entries.value.size)
        assertEquals(wake.toEpochMilli(), store.entries.value.single().wakeMillis)
        assertNull(store.entries.value.single().answer)
    }

    @Test fun `an alarm that clearly rang at the wake-up answers it without asking`() {
        val ring = wake.toEpochMilli() - 5 * 60_000L
        looks = listOf(AlarmClockSample(ring - 20 * 60_000L, ring))
        sync.note(wake)
        val answer = store.entries.value.single().answer!!
        assertTrue(answer.automatic)
        assertFalse(answer.natural)
    }

    @Test fun `an alarm set for later or seen long before proves nothing, the wearer is asked`() {
        val ring = wake.toEpochMilli() + 40 * 60_000L
        looks = listOf(AlarmClockSample(wake.toEpochMilli() - 600_000L, ring))
        sync.note(wake)
        assertNull(store.entries.value.single().answer)
    }

    @Test fun `the watch's answer settles the night, and the clock's proof does not override it`() {
        sync.note(wake)
        sync.answered(WearLinkWokeQuestion.Answer(wake.toEpochMilli() / 60_000L, natural = true, automatic = false), wake.toEpochMilli() + 1_800_000L)
        assertEquals(true, store.entries.value.single().answer?.natural)
        val ring = wake.toEpochMilli() - 5 * 60_000L
        looks = listOf(AlarmClockSample(ring - 20 * 60_000L, ring))
        sync.note(wake)
        assertEquals(true, store.entries.value.single().answer?.natural)
    }

    @Test fun `the answered days go to the watch, and a failed push never fails the sync`() = runTest {
        sync.note(wake)
        sync.answered(WearLinkWokeQuestion.Answer(wake.toEpochMilli() / 60_000L, natural = false, automatic = false), wake.toEpochMilli() + 1_800_000L)
        sync.sync(DEVICE, retry)
        assertEquals(listOf(listOf(WokeQuestionStore.dayOf(wake.toEpochMilli(), ZoneOffset.UTC))), pushed)
        pushFails = true
        sync.sync(DEVICE, retry)
        assertEquals(1, pushed.size)
    }

    private companion object {
        val DEVICE = BleSensorDevice(
            id = "watch-1", displayName = "Watch", address = "AA:BB:CC:DD:EE:FF", bluetoothName = "Watch", capabilities = emptySet(),
            enabled = true, wheelCircumferenceMm = null, addedAt = Instant.parse("2026-01-01T00:00:00Z"),
            kind = BleDeviceKind.WATCH, integration = DeviceIntegration.WEAROS, idSalt = "salt",
        )
    }
}
