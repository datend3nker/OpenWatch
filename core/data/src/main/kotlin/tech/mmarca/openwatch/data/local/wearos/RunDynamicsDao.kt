package tech.mmarca.openwatch.data.local.wearos

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface RunDynamicsDao {

    @Upsert
    suspend fun upsert(minutes: List<RunDynamicsMinuteEntity>)

    /** Every minute of the runs that started at [sinceMillis] or later, the runs and their minutes in order. */
    @Query(
        "SELECT * FROM run_dynamics_minutes WHERE workout_start_millis >= :sinceMillis " +
            "ORDER BY workout_start_millis, device_id, minute_millis",
    )
    fun observeSince(sinceMillis: Long): Flow<List<RunDynamicsMinuteEntity>>

    /** One watch's minutes of the runs that started at [sinceMillis] or later, in order. */
    @Query(
        "SELECT * FROM run_dynamics_minutes WHERE device_id = :deviceId AND workout_start_millis >= :sinceMillis " +
            "ORDER BY workout_start_millis, minute_millis",
    )
    fun observeOf(deviceId: String, sinceMillis: Long): Flow<List<RunDynamicsMinuteEntity>>
}
