package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.healthconnect.DayTotals

class WearOsDaySummariesTest {

    private val zone = ZoneOffset.UTC
    private val day = LocalDate.of(2026, 11, 9)

    private fun at(text: String) = Instant.parse(text)

    private fun stage(from: String, to: String, type: Int) = SleepSessionRecord.Stage(at(from), at(to), type)

    private fun session(from: String, to: String, stages: List<SleepSessionRecord.Stage> = emptyList()) = SleepSessionRecord(
        startTime = at(from), startZoneOffset = zone, endTime = at(to), endZoneOffset = zone,
        stages = stages, metadata = Metadata.manualEntry(),
    )

    @Test
    fun `the longest night ending on the day gives its sleep without awake stages`() {
        val night = session(
            "2026-11-08T23:00:00Z", "2026-11-09T06:00:00Z",
            listOf(
                stage("2026-11-08T23:00:00Z", "2026-11-08T23:20:00Z", SleepSessionRecord.STAGE_TYPE_AWAKE),
                stage("2026-11-08T23:20:00Z", "2026-11-09T02:00:00Z", SleepSessionRecord.STAGE_TYPE_LIGHT),
                stage("2026-11-09T02:00:00Z", "2026-11-09T03:00:00Z", SleepSessionRecord.STAGE_TYPE_DEEP),
                stage("2026-11-09T03:00:00Z", "2026-11-09T06:00:00Z", SleepSessionRecord.STAGE_TYPE_REM),
            ),
        )
        val nap = session("2026-11-09T13:00:00Z", "2026-11-09T13:30:00Z")
        val summary = WearOsDaySummaries.summaries(listOf(day), zone, listOf(night, nap), emptyList(), emptyMap()).single()
        assertEquals(400, summary.sleepMinutes)
        assertEquals(20, summary.awakeMinutes)
        assertEquals(160, summary.lightMinutes)
        assertEquals(60, summary.deepMinutes)
        assertEquals(180, summary.remMinutes)
    }

    @Test
    fun `the night's span and the clock minutes it began and ended come with it`() {
        val summary = WearOsDaySummaries.summaries(
            listOf(day), zone, listOf(session("2026-11-08T23:10:00Z", "2026-11-09T06:40:00Z")), emptyList(), emptyMap(),
        ).single()
        assertEquals(450, summary.bedMinutes)
        assertEquals(23 * 60 + 10, summary.bedStartMinute)
        assertEquals(6 * 60 + 40, summary.bedEndMinute)
    }

    @Test
    fun `a night without stages counts whole, and missing figures stay null`() {
        val summary = WearOsDaySummaries.summaries(
            listOf(day), zone, listOf(session("2026-11-08T23:00:00Z", "2026-11-09T06:00:00Z")), emptyList(), emptyMap(),
        ).single()
        assertEquals(420, summary.sleepMinutes)
        assertNull(summary.remMinutes)
        assertNull(summary.restingBpm)
        assertNull(summary.activeKcal)
    }

    @Test
    fun `the day takes its latest resting rate and its totals, within what the watch takes`() {
        val resting = listOf(
            RestingHeartRateRecord(at("2026-11-09T07:00:00Z"), zone, 58, Metadata.manualEntry()),
            RestingHeartRateRecord(at("2026-11-09T09:00:00Z"), zone, 54, Metadata.manualEntry()),
        )
        val summary = WearOsDaySummaries.summaries(
            listOf(day), zone, emptyList(), resting, mapOf(day to DayTotals(312.4, 4021.6)),
        ).single()
        assertEquals(54, summary.restingBpm)
        assertEquals(312, summary.activeKcal)
        assertEquals(4022, summary.distanceMetres)
        assertEquals(day.toEpochDay(), summary.epochDay)

        val ultra = WearOsDaySummaries.summaries(listOf(day), zone, emptyList(), emptyList(), mapOf(day to DayTotals(25_000.0, 600_000.0))).single()
        assertEquals(20_000, ultra.activeKcal)
        assertEquals(500_000, ultra.distanceMetres)
    }

    private fun night(date: String, celsius: Double) = WearOsSkinTemperatureImport.NightMedian(LocalDate.parse(date), celsius, 300)

    @Test
    fun `the morning's skin variation is last night's median against the phone's baseline`() {
        val nights = listOf(night("2026-11-05", 33.0), night("2026-11-06", 33.5), night("2026-11-07", 34.0), night("2026-11-08", 34.3))
        val summary = WearOsDaySummaries.summaries(listOf(day), zone, emptyList(), emptyList(), emptyMap(), nights).single()
        // The night of the 8th ends on the 9th; the baseline is the other nights' median, 33.5.
        assertEquals(80, summary.skinDelta100)
        assertNull(summary.skinNightsNeeded)
    }

    @Test
    fun `a night before the baseline says how many nights it still needs, a day without a night says nothing`() {
        val nights = listOf(night("2026-11-07", 34.0), night("2026-11-08", 34.3))
        val (before, morning) = WearOsDaySummaries.summaries(listOf(day.minusDays(1), day), zone, emptyList(), emptyList(), emptyMap(), nights)
        assertNull(morning.skinDelta100)
        assertEquals(2, morning.skinNightsNeeded)
        // The 8th's morning closed the night of the 7th: its baseline, like the phone's record, counts every other night.
        assertEquals(2, before.skinNightsNeeded)
        val noNight = WearOsDaySummaries.summaries(listOf(day.plusDays(1)), zone, emptyList(), emptyList(), emptyMap(), nights).single()
        assertNull(noNight.skinDelta100)
        assertNull(noNight.skinNightsNeeded)
    }

    @Test
    fun `the last days run oldest first to today`() {
        assertEquals(
            listOf(LocalDate.of(2026, 11, 7), LocalDate.of(2026, 11, 8), day),
            WearOsDaySummaries.lastDays(at("2026-11-09T12:00:00Z"), zone, 3),
        )
    }
}
