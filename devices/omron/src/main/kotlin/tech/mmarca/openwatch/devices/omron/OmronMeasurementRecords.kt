package tech.mmarca.openwatch.devices.omron

import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Pressure
import java.time.Instant
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.devices.core.measure.MeasurementRecords
import tech.mmarca.openwatch.devices.core.measure.PushedMeasurement
import tech.mmarca.openwatch.devices.core.saltedRecordId
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * A monitor's reading as Health Connect records, read back from what the sink kept: the
 * pressures, then the pulse it measured with them as a heart rate. Every id is
 * `omron_<the reading's key>`, salted by the device, so a reading read twice is one record and
 * two monitors never share one. What the monitor flags (an irregular pulse, movement, a loose
 * cuff) has no place in a Health Connect record and stays with the family.
 */
@Singleton
class OmronMeasurementRecords @Inject constructor() : MeasurementRecords {

    override fun records(device: BleSensorDevice, measurement: PushedMeasurement): List<Record> {
        val reading = OmronReading.decode(measurement.payload) ?: return emptyList()
        val record = reading.record ?: return emptyList()
        val time = reading.atMillis?.let(Instant::ofEpochMilli) ?: return emptyList()
        val offset = ZoneOffset.ofTotalSeconds(reading.offsetSeconds)
        val pressure = BloodPressureRecord(
            time = time,
            zoneOffset = offset,
            metadata = metadata(device, measurement.key),
            systolic = Pressure.millimetersOfMercury(record.systolicMmHg.toDouble()),
            diastolic = Pressure.millimetersOfMercury(record.diastolicMmHg.toDouble()),
            bodyPosition = BloodPressureRecord.BODY_POSITION_UNKNOWN,
            measurementLocation = BloodPressureRecord.MEASUREMENT_LOCATION_UNKNOWN,
        )
        val pulse = record.pulseBpm.takeIf { it in HEART_RATE_RANGE }?.let { bpm ->
            HeartRateRecord(
                startTime = time,
                startZoneOffset = offset,
                endTime = time,
                endZoneOffset = offset,
                samples = listOf(HeartRateRecord.Sample(time, bpm.toLong())),
                metadata = metadata(device, "${measurement.key}_pulse"),
            )
        }
        return listOfNotNull(pressure, pulse)
    }

    private fun metadata(device: BleSensorDevice, key: String) = Metadata.autoRecorded(
        device = Device(type = Device.TYPE_UNKNOWN, manufacturer = MANUFACTURER, model = OmronModel.named(device.bluetoothName)?.id),
        clientRecordId = saltedRecordId(RECORD_ID_PREFIX + key, device.idSalt),
    )

    companion object {
        /** What every record id of the family starts with, before the reading's own key. Stored: do not change it. */
        const val RECORD_ID_PREFIX = "omron_"

        /** The key a reading is kept and written under: its number, and the stamp the monitor gave it. */
        fun key(record: OmronRecord): String {
            // Digits put together by hand: a format would write them in the phone's own numerals.
            val stamp = record.time?.let { time ->
                listOf(time.year to 4, time.monthValue to 2, time.dayOfMonth to 2, time.hour to 2, time.minute to 2, time.second to 2)
                    .joinToString("") { (value, width) -> value.toString().padStart(width, '0') }
            }
            return "bp_${record.number}_${stamp ?: "u"}"
        }

        private const val MANUFACTURER = "OMRON"

        /** What Health Connect takes as a heart rate. */
        private val HEART_RATE_RANGE = 1..300
    }
}
