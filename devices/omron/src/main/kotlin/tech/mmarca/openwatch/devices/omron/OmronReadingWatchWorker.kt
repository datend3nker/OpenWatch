package tech.mmarca.openwatch.devices.omron

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * The reading watch's safety net, run by `WorkManager`: sets the listening up again in case
 * the system dropped it, which is also when a monitor whose sync failed is listened for again.
 * It connects to nothing. With no monitor left to listen for, [OmronReadingWatch.listen] ends
 * this work.
 */
class OmronReadingWatchWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        EntryPointAccessors.fromApplication(applicationContext, OmronReadingWatchWorkerEntryPoint::class.java)
            .omronReadingWatch()
            .listen()
        return Result.success()
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface OmronReadingWatchWorkerEntryPoint {
    fun omronReadingWatch(): OmronReadingWatch
}
