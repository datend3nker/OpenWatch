package tech.mmarca.openwatch.devices.huawei

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import tech.mmarca.openwatch.data.repository.contract.ActivityRepository
import tech.mmarca.openwatch.domain.model.ActivityWriteRequest

/** The activity writes as a test sees them: what was written, and the grants a write needs. */
class RecordingActivities : ActivityRepository {
    val written = mutableListOf<ActivityWriteRequest>()

    override fun activityWritePermissions(request: ActivityWriteRequest): Set<String> =
        setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class)) +
            if (request.bleSamples.heartRateSamples.isNotEmpty()) setOf(HealthPermission.getWritePermission(HeartRateRecord::class)) else emptySet()

    override suspend fun hasActivityWritePermission(request: ActivityWriteRequest): Boolean = true

    override suspend fun writeActivityEntry(request: ActivityWriteRequest): String = writeActivityEntries(listOf(request)).single()

    override suspend fun writeActivityEntries(requests: List<ActivityWriteRequest>): List<String> {
        written += requests
        return requests.map { "id" }
    }
}
