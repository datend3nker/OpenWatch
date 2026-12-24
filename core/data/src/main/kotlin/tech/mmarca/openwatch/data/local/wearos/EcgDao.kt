package tech.mmarca.openwatch.data.local.wearos

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface EcgDao {

    @Upsert
    suspend fun upsertRecordings(recordings: List<EcgRecordingEntity>)

    @Upsert
    suspend fun upsertChunks(chunks: List<EcgTraceChunkEntity>)

    /** The ECGs recorded at [sinceMillis] or later, newest first. */
    @Query("SELECT MAX(start_millis) FROM ecg_recordings WHERE device_id = :deviceId")
    suspend fun latestStart(deviceId: String): Long?

    @Query("SELECT * FROM ecg_recordings WHERE start_millis >= :sinceMillis ORDER BY start_millis DESC, device_id")
    fun observeSince(sinceMillis: Long): Flow<List<EcgRecordingEntity>>

    /** The chunks of the recordings at [sinceMillis] or later, in order. */
    @Query("SELECT * FROM ecg_trace_chunks WHERE recording_millis >= :sinceMillis ORDER BY device_id, chunk_millis")
    fun observeChunksSince(sinceMillis: Long): Flow<List<EcgTraceChunkEntity>>
}
