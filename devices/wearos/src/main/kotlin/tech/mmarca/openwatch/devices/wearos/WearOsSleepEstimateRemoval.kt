package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.SleepSessionRecord
import java.time.Instant
import kotlinx.coroutines.CancellationException
import tech.mmarca.openwatch.core.presentation.isPermissionFailure
import tech.mmarca.openwatch.data.repository.HealthRecordStore
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * Removes this watch's own sleep estimates from Health Connect: a night or a nap that gives way to
 * another app's session, and an earlier estimate of a nap found again under another onset. Another
 * watch's naps, under its own salt, stay. A refusal for want of the grant goes to the caller
 * ([WearOsSleepSessionWrites]); any other failure leaves the estimate, is logged and the sync goes on.
 */
internal class WearOsSleepEstimateRemoval(
    private val healthConnect: HealthConnectReads,
    private val importRepository: HealthRecordStore,
) {

    /** Deletes this watch's nap sessions in the window other than [keepId]. A failed read leaves them. */
    suspend fun otherNaps(from: Instant, to: Instant, keepId: String?, salt: String) {
        val stale = ArrayList<String>()
        try {
            healthConnect.forEachSyncRecordPage(SleepSessionRecord::class, from, to) { page ->
                for (record in page) {
                    val id = record.metadata.clientRecordId
                    if (id != null && id != keepId && WearOsSleepImport.isOwnNapId(id, salt)) stale += id
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WearOsLog.log("nap: could not read earlier estimates: $error")
            return
        }
        byIds(stale)
    }

    /** Deletes this watch's sleep sessions [ids]. True when they are gone; false when the delete failed (the caller tries again). */
    suspend fun byIds(ids: List<String>): Boolean {
        if (ids.isEmpty()) return true
        try {
            importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, ids)
            return true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (error is SecurityException || error.isPermissionFailure()) throw error
            WearOsLog.log("sleep: could not delete ${ids.size} earlier estimate(s): ${error::class.java.simpleName}")
            return false
        }
    }
}
