package tech.mmarca.openwatch.data.local.wearos

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PulseWaveDao {

    @Upsert
    suspend fun upsert(windows: List<PulseWaveEntity>)

    /** The windows that started at [sinceMillis] or later, oldest first. */
    @Query("SELECT * FROM pulse_wave_windows WHERE start_millis >= :sinceMillis ORDER BY start_millis, device_id")
    fun observeSince(sinceMillis: Long): Flow<List<PulseWaveEntity>>
}
