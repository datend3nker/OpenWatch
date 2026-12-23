package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A band's minutes as Health Connect records: one per minute and counter, an hour of heart rate, a day's resting rate. */
class HuaweiDayImportTest {

    private val zone = ZoneId.of("Europe/Madrid")
    private val device = HuaweiDayImport.device("HUAWEI Band 11-3F7", "CDY-B19")
    private val base = Instant.parse("2026-12-18T10:59:00Z").epochSecond

    private val minutes = listOf(
        HuaweiActivityMinute(base, steps = 100, calories = 3000, distanceMeters = 75, heartRate = 72),
        HuaweiActivityMinute(base + 60, steps = 0, heartRate = 70, oxygenSaturation = 97, restingHeartRate = 60),
        HuaweiActivityMinute(base + 120, steps = 80, calories = 2500, distanceMeters = 60, heartRate = 90, restingHeartRate = 58),
    )

    @Test
    fun `each minute with a count is a record of it, its count the version`() {
        val records = HuaweiDayImport.records(minutes, zone, salt = "", device = device)

        val steps = records.filterIsInstance<StepsRecord>()
        assertEquals(listOf(100L, 80L), steps.map { it.count })
        assertEquals("huawei_steps_${base * 1000}", steps.first().metadata.clientRecordId)
        assertEquals(100L, steps.first().metadata.clientRecordVersion)
        assertEquals(ZoneOffset.ofHours(1), steps.first().startZoneOffset)
        assertEquals(60L, steps.first().endTime.epochSecond - steps.first().startTime.epochSecond)
        assertEquals(listOf(75.0, 60.0), records.filterIsInstance<DistanceRecord>().map { it.distance.inMeters })
        // The band counts calories: a thousandth of a kilocalorie.
        assertEquals(listOf(3.0, 2.5), records.filterIsInstance<ActiveCaloriesBurnedRecord>().map { it.energy.inKilocalories })
    }

    @Test
    fun `heart rate is one record per clock hour, the last sample's time its version`() {
        val hours = HuaweiDayImport.records(minutes, zone, salt = "", device = device).filterIsInstance<HeartRateRecord>()

        assertEquals(2, hours.size)
        assertEquals(listOf(72L), hours[0].samples.map { it.beatsPerMinute })
        assertEquals(listOf(70L, 90L), hours[1].samples.map { it.beatsPerMinute })
        assertEquals("huawei_hr_${Instant.parse("2026-12-18T11:00:00Z").toEpochMilli()}", hours[1].metadata.clientRecordId)
        assertEquals(base + 120, hours[1].metadata.clientRecordVersion)
    }

    @Test
    fun `oxygen saturation per measured minute, resting heart rate once a day at its latest`() {
        val records = HuaweiDayImport.records(minutes, zone, salt = "", device = device)

        assertEquals(listOf(97.0), records.filterIsInstance<OxygenSaturationRecord>().map { it.percentage.value })
        val resting = records.filterIsInstance<RestingHeartRateRecord>().single()
        assertEquals(58L, resting.beatsPerMinute)
        assertEquals("huawei_rhr_2026-12-18", resting.metadata.clientRecordId)
    }

    @Test
    fun `a second band's records carry its salt, and the device says it is a Huawei band`() {
        val records = HuaweiDayImport.records(minutes, zone, salt = "ab12cd34", device = device)

        assertTrue(records.all { it.metadata.clientRecordId!!.endsWith("@ab12cd34") })
        assertEquals("Huawei", records.first().metadata.device!!.manufacturer)
        assertEquals(Device.TYPE_FITNESS_BAND, records.first().metadata.device!!.type)
        assertEquals(Device.TYPE_WATCH, HuaweiDayImport.device("HUAWEI WATCH FIT-0AB", null).type)
    }
}
