package tech.mmarca.openwatch.devices.core.sync

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.DeviceLog

/**
 * Owns the automatic watch sync schedule: the stored per-watch interval and
 * the `WorkManager` periodic work. One unique work per watch, named by
 * device id, so a new interval replaces the schedule. [restoreAll] covers
 * what WorkManager does not, and keeps any live schedule.
 */
@Singleton
class WatchAutoSyncScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val deviceRepository: DeviceRegistry,
    private val intervals: AutoSyncIntervalStore,
    private val syncPort: DeviceSyncPort,
) {

    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    /** Moves on after each choice stored here, so [intervalFlow] reads again. */
    private val revision = MutableStateFlow(0)

    fun interval(deviceId: String): AutoSyncInterval = intervals.autoSyncInterval(deviceId)

    /** [interval], now and again after each change made here. */
    fun intervalFlow(deviceId: String): Flow<AutoSyncInterval> =
        revision.map { interval(deviceId) }.distinctUntilChanged()

    /** Stores the choice and re-plans from now, so a shorter interval runs sooner. */
    fun setInterval(deviceId: String, interval: AutoSyncInterval) {
        intervals.setAutoSyncInterval(deviceId, interval)
        revision.update { it + 1 }
        if (interval.isOn) {
            enqueue(deviceId, interval, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE)
        } else {
            cancel(deviceId)
        }
    }

    /** Re-plans every paired watch from what is stored. Idempotent; KEEP leaves live schedules alone. */
    fun restoreAll() {
        // Runs from Application.onCreate. Not worth failing app start over.
        runCatching {
            deviceRepository.devices.forEach { device ->
                val interval = intervals.autoSyncInterval(device.id)
                // The work's name before the worker moved package: WorkManager will not
                // instantiate a class that is gone, nor update work to another class.
                workManager.cancelUniqueWork(legacyWorkName(device.id))
                if (interval.isOn && syncPort.canSync(device)) {
                    enqueue(device.id, interval, ExistingPeriodicWorkPolicy.KEEP)
                } else {
                    // A watch that stopped being syncable, or a schedule that outlived its preference.
                    cancel(device.id)
                }
            }
        }.onFailure { Log.log("could not restore the schedules: ${it::class.simpleName}") }
    }

    /** Stops a watch's schedule without touching the stored interval. */
    fun cancel(deviceId: String) {
        workManager.cancelUniqueWork(uniqueWorkName(deviceId))
        workManager.cancelUniqueWork(continuationWorkName(deviceId))
        workManager.cancelUniqueWork(announcedWorkName(deviceId))
        workManager.cancelUniqueWork(legacyWorkName(deviceId))
    }

    /**
     * A run its budget cut short: the rest, soon, as a one-time job beside the periodic one.
     * KEEP, so a continuation already queued is not queued twice.
     */
    fun continueSoon(deviceId: String, continuation: Int) {
        val request = OneTimeWorkRequestBuilder<WatchAutoSyncWorker>()
            .setInputData(WatchAutoSyncWorker.inputData(deviceId, continuation))
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        workManager.enqueueUniqueWork(continuationWorkName(deviceId), ExistingWorkPolicy.KEEP, request)
    }

    /**
     * A device said it holds something new: one run, now, whatever its interval, as a one-time
     * job, so the system keeps the app running for it. KEEP, so a device that goes on saying so
     * while the run waits adds nothing.
     *
     * The one expedited job the app asks for, where the system has them (Android 12): someone
     * just used the device, and with the phone idle beside it a plain job waits for the system
     * to next let jobs run, which can be hours. Such a job is no foreground service and shows
     * nothing; it takes no battery constraint, and past the app's share of them it runs as a
     * plain job. Before Android 12 an expedited request is a foreground service, which no
     * unasked-for sync takes: there it is a plain job, with the battery constraint the others have.
     */
    fun syncAnnounced(deviceId: String) {
        val request = OneTimeWorkRequestBuilder<WatchAutoSyncWorker>()
            .setInputData(WatchAutoSyncWorker.inputData(deviceId, announced = true))
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                } else {
                    setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                }
            }
            .build()
        workManager.enqueueUniqueWork(announcedWorkName(deviceId), ExistingWorkPolicy.KEEP, request)
    }

    /** Removal: the schedule goes with the watch, and so does the choice. */
    fun forget(deviceId: String) {
        cancel(deviceId)
        intervals.setAutoSyncInterval(deviceId, AutoSyncInterval.OFF)
        revision.update { it + 1 }
    }

    private fun enqueue(
        deviceId: String,
        interval: AutoSyncInterval,
        policy: ExistingPeriodicWorkPolicy,
    ) {
        val request = PeriodicWorkRequestBuilder<WatchAutoSyncWorker>(
            interval.minutes.toLong(),
            TimeUnit.MINUTES,
        )
            .setInputData(WatchAutoSyncWorker.inputData(deviceId))
            // Battery only: the sync is Bluetooth, and the app has no internet permission.
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, RETRY_BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        workManager.enqueueUniquePeriodicWork(uniqueWorkName(deviceId), policy, request)
    }

    companion object {
        /** A watch out of range is usually back within minutes. */
        private const val RETRY_BACKOFF_MINUTES = 10L

        fun uniqueWorkName(deviceId: String): String = "device-auto-sync-$deviceId"

        private fun continuationWorkName(deviceId: String): String = "device-auto-sync-more-$deviceId"

        private fun announcedWorkName(deviceId: String): String = "device-announced-sync-$deviceId"

        /** What [uniqueWorkName] was while the worker lived in `features/watches`. */
        private fun legacyWorkName(deviceId: String): String = "watch-auto-sync-$deviceId"

        private val Log = DeviceLog("DeviceAutoSync")
    }
}
