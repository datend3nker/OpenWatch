package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import java.time.Instant
import java.time.ZoneId
import tech.mmarca.openwatch.devices.core.saltedRecordId

/**
 * Maps a band's nights onto Health Connect records:
 *
 * - a sleep session per night with the band's stages (light, deep, REM, awake), or a nap, its
 *   minutes asleep, named by when its record starts, the night's end its version so a night the
 *   band finished since replaces its first version;
 * - the night's average breathing rate, at the time the band says the wearer woke.
 *
 * Pure: no Android, so it is testable without a device.
 */
object HuaweiSleepImport {

    const val SLEEP_PREFIX = "huawei_sleep_"
    const val NAP_PREFIX = "huawei_nap_"
    const val BREATH_PREFIX = "huawei_sleep_rr_"

    fun records(nights: List<HuaweiSleepNight>, zone: ZoneId, salt: String, device: Device): List<Record> =
        nights.mapNotNull { session(it, zone, salt, device) } + nights.mapNotNull { breath(it, zone, salt, device) }

    private fun session(night: HuaweiSleepNight, zone: ZoneId, salt: String, device: Device): SleepSessionRecord? {
        if (night.spans.isEmpty()) return null
        val start = Instant.ofEpochSecond(night.spans.first().startEpochSecond)
        val last = night.spans.last()
        val end = Instant.ofEpochSecond(last.startEpochSecond + last.minutes * MINUTE)
        val nap = night.isNap
        return SleepSessionRecord(
            startTime = start,
            startZoneOffset = zone.rules.getOffset(start),
            endTime = end,
            endZoneOffset = zone.rules.getOffset(end),
            title = if (nap) "Nap" else "Sleep",
            notes = null,
            stages = night.spans.map { span ->
                SleepSessionRecord.Stage(
                    startTime = Instant.ofEpochSecond(span.startEpochSecond),
                    endTime = Instant.ofEpochSecond(span.startEpochSecond + span.minutes * MINUTE),
                    stage = stage(span.stage),
                )
            },
            metadata = Metadata.autoRecorded(
                device = device,
                clientRecordId = saltedRecordId("${if (nap) NAP_PREFIX else SLEEP_PREFIX}${night.recordStart * MILLIS}", salt),
                clientRecordVersion = end.epochSecond,
            ),
        )
    }

    private fun breath(night: HuaweiSleepNight, zone: ZoneId, salt: String, device: Device): RespiratoryRateRecord? {
        val rate = night.averageBreathRate ?: return null
        val at = Instant.ofEpochSecond(night.wakeupTime ?: night.spans.lastOrNull()?.let { it.startEpochSecond + it.minutes * MINUTE } ?: return null)
        return RespiratoryRateRecord(
            time = at,
            zoneOffset = zone.rules.getOffset(at),
            rate = rate.toDouble(),
            metadata = Metadata.autoRecorded(
                device = device,
                clientRecordId = saltedRecordId("$BREATH_PREFIX${night.recordStart * MILLIS}", salt),
                clientRecordVersion = at.epochSecond,
            ),
        )
    }

    private fun stage(stage: HuaweiSleepStage): Int = when (stage) {
        HuaweiSleepStage.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
        HuaweiSleepStage.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
        HuaweiSleepStage.REM -> SleepSessionRecord.STAGE_TYPE_REM
        HuaweiSleepStage.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
        HuaweiSleepStage.NAP -> SleepSessionRecord.STAGE_TYPE_SLEEPING
    }

    private const val MINUTE = 60L
    private const val MILLIS = 1000L
}
