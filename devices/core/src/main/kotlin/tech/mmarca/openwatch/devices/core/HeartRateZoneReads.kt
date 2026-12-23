package tech.mmarca.openwatch.devices.core

import androidx.health.connect.client.records.RestingHeartRateRecord
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import tech.mmarca.healthcalculations.insights.HeartRateZoneBasis
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.healthcalculations.insights.observedMaxHeartRateLookbackDays
import tech.mmarca.healthcalculations.preferences.BodyProfile
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * What a watch's heart rate zones rest on at [now] ([HeartRateZoneBasis], from health-calculations,
 * the same as OpenVitals'): the maximum and the resting heart rate from [profile], else the highest
 * heart rate Health Connect holds for the year before and the latest night's resting rate. Null
 * with no basis. Every family sends its watch the zones of this one basis.
 */
suspend fun HealthConnectReads.heartRateZoneBasis(profile: BodyProfile, now: Instant, zone: ZoneId): HeartRateZones.Basis? {
    val observed = readMaxHeartRate(now.minus(Duration.ofDays(observedMaxHeartRateLookbackDays)), now)?.toInt()
    return HeartRateZoneBasis.of(profile, now.atZone(zone).toLocalDate(), observed, latestNightRestingBpm(now))
}

/**
 * The latest night's resting heart rate of the week before [before], from any app: what
 * [HeartRateZoneBasis] judges an observed maximum by, for the zones and a workout's figures.
 */
suspend fun HealthConnectReads.latestNightRestingBpm(before: Instant): Int? {
    var latest: RestingHeartRateRecord? = null
    forEachSyncRecordPage(RestingHeartRateRecord::class, before.minus(RESTING_LOOKBACK), before) { page ->
        for (record in page.filterIsInstance<RestingHeartRateRecord>()) if (latest == null || record.time > latest!!.time) latest = record
    }
    return latest?.beatsPerMinute?.toInt()
}

private val RESTING_LOOKBACK: Duration = Duration.ofDays(7)
