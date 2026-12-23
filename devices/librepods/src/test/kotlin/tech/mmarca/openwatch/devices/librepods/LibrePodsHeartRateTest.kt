package tech.mmarca.openwatch.devices.librepods

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.LiveReadingKind
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/** LibrePods' records read back as live readings: what came since the last read, only while someone collects, and only with the grants. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibrePodsHeartRateTest {

    private val start: Instant = Instant.parse("2026-12-19T10:00:00Z")
    private var granted = setOf(HeartRate, Background)
    private var otherAppsVisible = true
    private var backgroundAvailable = true

    /** What LibrePods has written so far, by the time each sample was measured. */
    private val written = mutableListOf<HeartRateRecord.Sample>()
    private val asked = mutableListOf<Pair<Instant, Instant>>()
    private var failNext = false

    private val reads = mockk<HealthConnectReads> {
        coEvery { grantedPermissions() } answers { granted }
        coEvery { readsOtherAppsDataNow() } answers { otherAppsVisible }
        every { isBackgroundReadAvailable() } answers { backgroundAvailable }
        coEvery { readHeartRateSamples(LibrePods.PACKAGE, any(), any(), any()) } answers {
            val after = secondArg<Instant>()
            val until = thirdArg<Instant>()
            asked += after to until
            if (failNext) {
                failNext = false
                throw IOException("Rate limited request quota has been exceeded")
            }
            written.filter { it.time.isAfter(after) && !it.time.isAfter(until) }.sortedBy { it.time }.takeLast(arg(3))
        }
    }

    private fun TestScope.stream() = LibrePodsHeartRate(reads, backgroundScope) { start.plusMillis(testScheduler.currentTime) }

    private fun TestScope.collect(heartRate: LibrePodsHeartRate): MutableList<LiveReading> {
        val readings = mutableListOf<LiveReading>()
        backgroundScope.launch { heartRate.readings(earbuds).collect { readings += it } }
        runCurrent()
        return readings
    }

    /** LibrePods writes a reading a second, from [fromSecond] to [toSecond] after the start. */
    private fun writeSeconds(fromSecond: Long, toSecond: Long, bpm: Long = 120) {
        for (second in fromSecond..toSecond) written += HeartRateRecord.Sample(start.plusSeconds(second), bpm + second)
    }

    @Test
    fun `each sample is a reading at the time it was measured, and the next read starts after the newest`() = runTest {
        writeSeconds(-5, 0)
        val readings = collect(stream())

        assertEquals((-5L..0L).map { reading(it, 120 + it) }, readings)

        writeSeconds(1, 10)
        advanceTimeBy(LibrePodsHeartRate.POLL.toMillis())
        runCurrent()

        assertEquals((-5L..10L).map { reading(it, 120 + it) }, readings)
        assertEquals(start, asked[1].first)
    }

    @Test
    fun `the first read looks back only as far as a reading still counts as live`() = runTest {
        writeSeconds(-60, 0)
        val readings = collect(stream())

        assertEquals(start.minus(LibrePodsHeartRate.LOOK_BACK), asked.single().first)
        assertEquals(30, readings.size)
    }

    @Test
    fun `a sample outside a heart rate's range is no reading`() = runTest {
        written += HeartRateRecord.Sample(start.minusSeconds(2), 300)
        written += HeartRateRecord.Sample(start.minusSeconds(1), 1)
        val readings = collect(stream())

        assertEquals(listOf(reading(-2, 300), reading(-1, 1)), readings)
    }

    @Test
    fun `without the heart rate grant, or out of sight of other apps' records, nothing is read`() = runTest {
        granted = setOf(Background)
        writeSeconds(-5, 0)
        val readings = collect(stream())
        advanceTimeBy(LibrePodsHeartRate.POLL.toMillis())
        runCurrent()

        granted = setOf(HeartRate)
        otherAppsVisible = false
        advanceTimeBy(LibrePodsHeartRate.POLL.toMillis())
        runCurrent()

        assertEquals(emptyList<LiveReading>(), readings)
        coVerify(exactly = 0) { reads.readHeartRateSamples(any(), any(), any(), any()) }
    }

    @Test
    fun `a failed read is waited out longer, and the next takes up what came meanwhile`() = runTest {
        failNext = true
        writeSeconds(-5, 0)
        val readings = collect(stream())
        advanceTimeBy(LibrePodsHeartRate.POLL.toMillis())
        runCurrent()
        assertEquals(1, asked.size)

        writeSeconds(1, 40)
        advanceTimeBy(LibrePodsHeartRate.AFTER_FAILURE.toMillis() - LibrePodsHeartRate.POLL.toMillis())
        runCurrent()

        // A minute late: only the last LOOK_BACK of it is live.
        assertEquals(2, asked.size)
        assertEquals((31L..40L).map { reading(it, 120 + it) }, readings)
    }

    @Test
    fun `nothing is read while no one collects`() = runTest {
        stream()
        advanceTimeBy(LibrePodsHeartRate.POLL.toMillis() * 3)

        coVerify(exactly = 0) { reads.readHeartRateSamples(any(), any(), any(), any()) }
    }

    @Test
    fun `the device screen asks for the heart rate read, and the background read where Health Connect has it`() = runTest {
        granted = emptySet()
        assertEquals(setOf(HeartRate, Background), stream().missingGrants())

        backgroundAvailable = false
        assertEquals(setOf(HeartRate), stream().missingGrants())

        granted = setOf(HeartRate, Background)
        backgroundAvailable = true
        assertEquals(emptySet<String>(), stream().missingGrants())
    }

    private fun reading(second: Long, bpm: Long) =
        LiveReading(LiveReadingKind.HEART_RATE, start.plusSeconds(second).toEpochMilli(), bpm.toDouble())

    private companion object {
        val HeartRate = HealthPermission.getReadPermission(HeartRateRecord::class)
        const val Background = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND

        val earbuds = BleSensorDevice(
            id = "earbuds",
            displayName = "AirPods Pro",
            address = "AA:BB:CC:DD:EE:FF",
            bluetoothName = "AirPods Pro",
            capabilities = emptySet(),
            enabled = true,
            wheelCircumferenceMm = null,
            addedAt = Instant.EPOCH,
            kind = LibrePods.EARBUDS,
            integration = LibrePods.INTEGRATION,
        )
    }
}
