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
    @Query("SELECT * FROM ecg_recordings WHERE start_millis >= :sinceMillis ORDER BY start_millis DESC, device_id")
    fun observeSince(sinceMillis: Long): Flow<List<EcgRecordingEntity>>

    /** One device's ECGs, newest first. */
    @Query("SELECT * FROM ecg_recordings WHERE device_id = :deviceId ORDER BY start_millis DESC")
    fun observeOf(deviceId: String): Flow<List<EcgRecordingEntity>>

    /** The chunks of the recordings at [sinceMillis] or later, in order. */
    @Query("SELECT * FROM ecg_trace_chunks WHERE recording_millis >= :sinceMillis ORDER BY device_id, chunk_millis")
    fun observeChunksSince(sinceMillis: Long): Flow<List<EcgTraceChunkEntity>>

    /** A recording's trace, its chunks in order. */
    @Query("SELECT * FROM ecg_trace_chunks WHERE device_id = :deviceId AND recording_millis = :recordingMillis ORDER BY chunk_millis")
    suspend fun chunksOf(deviceId: String, recordingMillis: Long): List<EcgTraceChunkEntity>
}
