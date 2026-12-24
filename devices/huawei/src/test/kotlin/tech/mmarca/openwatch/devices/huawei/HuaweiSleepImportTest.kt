package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A band's nights as sleep sessions and breathing rates. */
class HuaweiSleepImportTest {

    private val zone = ZoneId.of("Europe/Madrid")
    private val device = HuaweiDayImport.device("HUAWEI Band 11-3F7", "CDY-B19")
    private val bed = 1_766_009_400L

    private fun night(spans: List<HuaweiSleepSpan>, breath: Int? = 14) = HuaweiSleepNight(
        recordStart = bed, recordEnd = bed + 3 * 3600, bedTime = bed, fallAsleepTime = bed + 600, wakeupTime = bed + 3 * 3600,
        risingTime = null, sleepScore = 80, sleepLatencyMinutes = 10, sleepEfficiency = 90, wakeCount = 1, minHeartRate = 50,
        maxHeartRate = 70, averageBreathRate = breath, minOxygenSaturation = 93.0, maxOxygenSaturation = 99.0, disturbanceIndex = 2,
        spans = spans,
    )

    @Test
    fun `a night is a sleep session with the band's stages, named by its record`() {
        val spans = listOf(
            HuaweiSleepSpan(bed, 10, HuaweiSleepStage.AWAKE),
            HuaweiSleepSpan(bed + 600, 60, HuaweiSleepStage.LIGHT),
            HuaweiSleepSpan(bed + 4200, 30, HuaweiSleepStage.DEEP),
            HuaweiSleepSpan(bed + 6000, 20, HuaweiSleepStage.REM),
        )

        val records = HuaweiSleepImport.records(listOf(night(spans)), zone, salt = "", device = device)

        val session = records.filterIsInstance<SleepSessionRecord>().single()
        assertEquals("Sleep", session.title)
        assertEquals(
            listOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_LIGHT, SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_REM),
            session.stages.map { it.stage },
        )
        assertEquals(bed + 7200, session.endTime.epochSecond)
        assertEquals("huawei_sleep_${bed * 1000}", session.metadata.clientRecordId)
        assertEquals(bed + 7200, session.metadata.clientRecordVersion)
        val breath = records.filterIsInstance<RespiratoryRateRecord>().single()
        assertEquals(14.0, breath.rate, 0.0)
        assertEquals(bed + 3 * 3600, breath.time.epochSecond)
    }

    @Test
    fun `a nap is named as one, and a night without stages or breath writes nothing of them`() {
        val nap = HuaweiSleepImport.records(listOf(night(listOf(HuaweiSleepSpan(bed, 30, HuaweiSleepStage.NAP)), breath = null)), zone, "", device)

        val session = nap.single() as SleepSessionRecord
        assertEquals("Nap", session.title)
        assertTrue(session.metadata.clientRecordId!!.startsWith(HuaweiSleepImport.NAP_PREFIX))
        assertEquals(SleepSessionRecord.STAGE_TYPE_SLEEPING, session.stages.single().stage)
        assertTrue(HuaweiSleepImport.records(listOf(night(emptyList(), breath = null)), zone, "", device).isEmpty())
    }
}
