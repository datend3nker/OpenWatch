package tech.mmarca.openwatch.devices.wearos

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.healthcalculations.insights.WearNight
import tech.mmarca.healthcalculations.insights.WearSleepFixtures
import tech.mmarca.healthcalculations.model.WearSleepMinute
import tech.mmarca.openwatch.wearlink.DaySummary
import tech.mmarca.openwatch.wearlink.WatchNightSummary
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/** The watch's own night is the one a sync brings back: the same minutes through both paths. */
class WatchNightParityTest {

    private val zone = WearSleepFixtures.zone
    private val date = LocalDate.of(2026, 10, 8)
    private val minutes = WearSleepFixtures.wornNight(date.minusDays(1).atTime(23, 0).toInstant(zone))

    private fun WearSleepMinute.wire() = WearLinkProtocol.SleepMinute(
        epochMillis = time.toEpochMilli(),
        kind = WearLinkProtocol.MinuteKind.valueOf(kind.name),
        offsetSeconds = zoneOffset.totalSeconds,
        flags = flags.bits,
        sampleCount = sampleCount,
        movement10 = Math.round(movement * 10),
        bpm = heartRate?.let(Math::round),
        heartRateSd10 = heartRateSd?.let { Math.round(it * 10) },
        heartRateSamples = heartRateSamples,
        meanMilliG = IntArray(3) { Math.round(meanG[it] * 1000) },
        sdMilliG = IntArray(3) { Math.round(sdG[it] * 1000) },
        zAngleMin = zAngleMin?.let(Math::round),
        zAngleMax = zAngleMax?.let(Math::round),
        zAngleDelta10 = zAngleDelta?.let { Math.round(it * 10) },
    )

    @Test
    fun `the watch's figures are the ones the phone sends for the same night`() {
        val rows = minutes.map { it.wire() }
        // The phone works from the rows as they come over the link.
        val pulled = rows.map(tech.mmarca.openwatch.wearlink.SleepMinuteMapping::toDomain)
        val night = checkNotNull(WearNight.estimate(pulled, date, zone))
        val record = checkNotNull(WearOsSleepImport.record(night, date, zone, version = 1))
        val resting = checkNotNull(WearNight.restingHeartRate(pulled, night))
        val phone = WearOsDaySummaries.summaries(listOf(date), zone, listOf(record), emptyList(), emptyMap()).single()

        assertEquals(phone.copy(restingBpm = resting), WatchNightSummary.of(rows, date, zone))
    }

    @Test
    fun `the phone's night stands whole, and the watch fills only what is missing`() {
        val own = DaySummary(20_000, sleepMinutes = 400, deepMinutes = 60, restingBpm = 50)

        assertEquals(own, WatchNightSummary.fill(null, own))
        assertEquals(
            DaySummary(20_000, sleepMinutes = 420, restingBpm = 50, activeKcal = 200),
            WatchNightSummary.fill(DaySummary(20_000, sleepMinutes = 420, activeKcal = 200), own),
        )
        assertEquals(own.copy(restingBpm = 55), WatchNightSummary.fill(DaySummary(20_000, restingBpm = 55), own))
        assertNull(WatchNightSummary.of(emptyList(), date, zone))
    }
}
