package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.StepsRecord
import java.time.Instant
import tech.mmarca.healthcalculations.insights.StepsInMinute
import tech.mmarca.openwatch.devices.core.recordIdSalt
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * The step minutes the watch with id salt [salt] recorded from [from] to [until], oldest first: its own
 * minute records only ([WearOsStepsImport]), so another app's steps of the same minutes do not count twice.
 * What a run's cadence and stride ([WearOsWorkoutFigures]) rest on. Read as this app's own records: the app
 * may write steps and not read them, and Health Connect refuses it anyone's else.
 */
internal suspend fun HealthConnectReads.watchStepMinutes(from: Instant, until: Instant, salt: String): List<StepsInMinute> {
    val minutes = ArrayList<StepsInMinute>()
    forEachOwnRecordPage(StepsRecord::class, from, until) { page ->
        for (record in page.filterIsInstance<StepsRecord>()) {
            val id = record.metadata.clientRecordId ?: continue
            if (!id.startsWith(WearOsStepsImport.CLIENT_ID_PREFIX) || recordIdSalt(id) != salt) continue
            minutes += StepsInMinute(record.startTime, record.count.toInt())
        }
    }
    return minutes.sortedBy { it.minuteStart }
}
