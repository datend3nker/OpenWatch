package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Pressure
import java.time.Instant
import java.time.ZoneId
import tech.mmarca.openwatch.devices.core.saltedRecordId

/**
 * A reading of a watch's cuff as Health Connect records: the pressures, then the pulse it
 * counted with them as a heart rate. The watch's other values of a reading (its flags) have no
 * place in a record and are not read.
 */
object HuaweiBloodPressureImport {

    /** What every record id starts with, before the reading's moment in milliseconds. Stored: do not change it. */
    const val RECORD_ID_PREFIX = "huawei_bp_"

    /** What Health Connect takes, in mmHg; its records refuse a pressure outside. */
    private val SYSTOLIC_RANGE = 20.0..200.0
    private val DIASTOLIC_RANGE = 10.0..180.0
    private val PULSE_RANGE = 1.0..300.0

    /** The records of [entry]; none where a pressure is missing or outside what Health Connect takes. */
    fun records(entry: HuaweiDictionaryEntry, zone: ZoneId, salt: String, device: Device): List<Record> {
        val systolic = entry.numbers[HuaweiDictionarySync.BLOOD_PRESSURE_SYSTOLIC]?.takeIf { it in SYSTOLIC_RANGE } ?: return emptyList()
        val diastolic = entry.numbers[HuaweiDictionarySync.BLOOD_PRESSURE_DIASTOLIC]?.takeIf { it in DIASTOLIC_RANGE } ?: return emptyList()
        val time = Instant.ofEpochMilli(entry.startMillis)
        val offset = zone.rules.getOffset(time)
        fun metadata(suffix: String) = Metadata.autoRecorded(
            device = device,
            clientRecordId = saltedRecordId("$RECORD_ID_PREFIX${entry.startMillis}$suffix", salt),
            clientRecordVersion = maxOf(entry.modifiedMillis, entry.endMillis),
        )
        val pressure = BloodPressureRecord(
            time = time,
            zoneOffset = offset,
            metadata = metadata(""),
            systolic = Pressure.millimetersOfMercury(systolic),
            diastolic = Pressure.millimetersOfMercury(diastolic),
            bodyPosition = BloodPressureRecord.BODY_POSITION_UNKNOWN,
            measurementLocation = BloodPressureRecord.MEASUREMENT_LOCATION_UNKNOWN,
        )
        val pulse = entry.numbers[HuaweiDictionarySync.BLOOD_PRESSURE_PULSE]?.takeIf { it in PULSE_RANGE }?.let { bpm ->
            HeartRateRecord(
                startTime = time,
                startZoneOffset = offset,
                endTime = time,
                endZoneOffset = offset,
                samples = listOf(HeartRateRecord.Sample(time, bpm.toLong())),
                metadata = metadata("_pulse"),
            )
        }
        return listOfNotNull(pressure, pulse)
    }
}
