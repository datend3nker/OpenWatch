package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import java.time.Instant
import java.time.ZoneId
import tech.mmarca.openwatch.devices.core.saltedRecordId

/**
 * Maps a band's minutes onto Health Connect records, each with a deterministic id salted by the
 * band, so a minute fetched again updates its record and never adds a second:
 *
 * - steps, distance and active calories: one record per minute that has any, the count itself
 *   the version, so a minute that grew replaces its record and an unchanged one does nothing;
 * - heart rate: one record per clock hour, its samples the minutes that measured one, the last
 *   sample's time the version, so an hour that filled up since replaces its record;
 * - oxygen saturation: one record per minute that measured it;
 * - resting heart rate: one record per day, the band's latest value of that day at the minute it
 *   came with.
 *
 * Every record is the band's own measurement (auto-recorded by a fitness band or watch, Huawei's).
 * Pure: no Android, so it is testable without a device.
 */
object HuaweiDayImport {

    const val STEPS_PREFIX = "huawei_steps_"
    const val DISTANCE_PREFIX = "huawei_distance_"
    const val CALORIES_PREFIX = "huawei_active_kcal_"
    const val HEART_RATE_PREFIX = "huawei_hr_"
    const val OXYGEN_PREFIX = "huawei_spo2_"
    const val RESTING_PREFIX = "huawei_rhr_"

    fun records(minutes: List<HuaweiActivityMinute>, zone: ZoneId, salt: String, device: Device): List<Record> =
        counters(minutes, zone, salt, device) + heartRate(minutes, salt, device) + oxygen(minutes, zone, salt, device) +
            resting(minutes, zone, salt, device)

    /**
     * What the band is, as Health Connect records it: a band or a watch by the name it advertises
     * ([bluetoothName]), made by Huawei, of the [model] it says it is.
     */
    fun device(bluetoothName: String?, model: String?): Device = Device(
        type = if (bluetoothName?.contains("band", ignoreCase = true) == true) Device.TYPE_FITNESS_BAND else Device.TYPE_WATCH,
        manufacturer = "Huawei",
        model = model,
    )

    private fun counters(minutes: List<HuaweiActivityMinute>, zone: ZoneId, salt: String, device: Device): List<Record> =
        minutes.flatMap { minute ->
            val start = Instant.ofEpochSecond(minute.startEpochSecond)
            val end = start.plusSeconds(MINUTE)
            val startOffset = zone.rules.getOffset(start)
            val endOffset = zone.rules.getOffset(end)
            val millis = start.toEpochMilli()
            listOfNotNull(
                minute.steps?.takeIf { it > 0 }?.let { steps ->
                    StepsRecord(start, startOffset, end, endOffset, steps.toLong(), metadata(STEPS_PREFIX, millis, salt, steps.toLong(), device))
                },
                minute.distanceMeters?.takeIf { it > 0 }?.let { meters ->
                    DistanceRecord(
                        start, startOffset, end, endOffset, Length.meters(meters.toDouble()),
                        metadata(DISTANCE_PREFIX, millis, salt, meters.toLong(), device),
                    )
                },
                minute.calories?.takeIf { it > 0 }?.let { calories ->
                    ActiveCaloriesBurnedRecord(
                        start, startOffset, end, endOffset, Energy.kilocalories(calories / CALORIES_PER_KCAL),
                        metadata(CALORIES_PREFIX, millis, salt, calories.toLong(), device),
                    )
                },
            )
        }

    private fun heartRate(minutes: List<HuaweiActivityMinute>, salt: String, device: Device): List<Record> =
        minutes.filter { it.heartRate != null }
            .groupBy { it.startEpochSecond / HOUR }
            .map { (hour, measured) ->
                val first = Instant.ofEpochSecond(measured.first().startEpochSecond)
                val last = Instant.ofEpochSecond(measured.last().startEpochSecond)
                HeartRateRecord(
                    startTime = first,
                    startZoneOffset = null,
                    endTime = if (last.isAfter(first)) last else first.plusSeconds(1),
                    endZoneOffset = null,
                    samples = measured.map { HeartRateRecord.Sample(Instant.ofEpochSecond(it.startEpochSecond), it.heartRate!!.toLong()) },
                    metadata = metadata(HEART_RATE_PREFIX, hour * HOUR * MILLIS, salt, last.epochSecond, device),
                )
            }

    private fun oxygen(minutes: List<HuaweiActivityMinute>, zone: ZoneId, salt: String, device: Device): List<Record> =
        minutes.mapNotNull { minute ->
            val percent = minute.oxygenSaturation ?: return@mapNotNull null
            val time = Instant.ofEpochSecond(minute.startEpochSecond)
            OxygenSaturationRecord(
                time = time,
                zoneOffset = zone.rules.getOffset(time),
                percentage = Percentage(percent.toDouble()),
                metadata = metadata(OXYGEN_PREFIX, time.toEpochMilli(), salt, percent.toLong(), device),
            )
        }

    private fun resting(minutes: List<HuaweiActivityMinute>, zone: ZoneId, salt: String, device: Device): List<Record> =
        minutes.filter { it.restingHeartRate != null }
            .groupBy { Instant.ofEpochSecond(it.startEpochSecond).atZone(zone).toLocalDate() }
            .map { (day, measured) ->
                val latest = measured.maxBy { it.startEpochSecond }
                val time = Instant.ofEpochSecond(latest.startEpochSecond)
                RestingHeartRateRecord(
                    time = time,
                    zoneOffset = zone.rules.getOffset(time),
                    beatsPerMinute = latest.restingHeartRate!!.toLong(),
                    metadata = Metadata.autoRecorded(
                        device = device,
                        clientRecordId = saltedRecordId("$RESTING_PREFIX$day", salt),
                        clientRecordVersion = latest.startEpochSecond,
                    ),
                )
            }

    private fun metadata(prefix: String, millis: Long, salt: String, version: Long, device: Device): Metadata =
        Metadata.autoRecorded(device = device, clientRecordId = saltedRecordId("$prefix$millis", salt), clientRecordVersion = version)

    private const val MINUTE = 60L
    private const val HOUR = 3600L
    private const val MILLIS = 1000L
    private const val CALORIES_PER_KCAL = 1000.0
}
