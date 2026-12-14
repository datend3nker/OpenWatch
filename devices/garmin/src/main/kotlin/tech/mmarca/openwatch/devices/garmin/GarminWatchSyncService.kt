package tech.mmarca.openwatch.devices.garmin

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import tech.mmarca.openwatch.core.presentation.isPermissionFailure
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.RadioLeaseBusyException
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncPort
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncProgress
import tech.mmarca.openwatch.devices.core.sync.DeviceSyncResult
import tech.mmarca.openwatch.devices.core.sync.HealthSeries
import tech.mmarca.openwatch.devices.core.sync.SkipReason
import tech.mmarca.openwatch.devices.core.sync.SkippedSeries
import tech.mmarca.openwatch.devices.core.sync.SyncFailure
import tech.mmarca.openwatch.devices.core.sync.SyncTally
import tech.mmarca.openwatch.devices.core.sync.SyncTrigger
import tech.mmarca.openwatch.devices.core.withRadioLease
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectSyncDisabledException
import tech.mmarca.openwatch.healthconnect.isHealthConnectRateLimit
import kotlinx.coroutines.plus
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.devices.core.RadioLeaseRegistry
import tech.mmarca.openwatch.core.performance.DefaultDispatcherProvider
import tech.mmarca.openwatch.core.performance.DispatcherProvider

/**
 * Drives one sync with a Garmin watch: take the radio lease, open the link,
 * run the GFDI session, import, record what was taken, stamp the device.
 * Everything below it is radio-free; everything above knows nothing of COBS.
 */
@Singleton
class GarminWatchSyncService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bleDeviceRepository: DeviceRegistry,
    private val stateStore: GarminDeviceStateStore,
    private val downloadImport: GarminDownloadImport,
    /** Keeps a copy of every download before the watch archives it. */
    private val fileStore: GarminFileStore,
    /** Everything that touches Bluetooth. A test hands over a fake and drives a whole sync. */
    private val radio: GarminRadio,
    /** The hydration widget's drinks, which a sync hands to Health Connect again if they wait. */
    private val hydration: GarminHydrationStore,
    @ApplicationScope appScope: CoroutineScope,
    private val radioLeases: RadioLeaseRegistry,
    private val dispatchers: DispatcherProvider = DefaultDispatcherProvider,
    private val traces: GarminSyncTraces = GarminSyncTraces(),
) : DeviceSyncPort {

    private val syncMutex = Mutex()

    /** Outlives one sync: closing the sync screen must not cancel the chain rebuild it started. */
    private val rebuildScope = appScope + dispatchers.io

    init {
        // Idempotent, and a no-op outside debug builds.
        GarminLog.installLogcatSink()
    }

    /** A watch OR an Edge bike computer — both pull recorded FIT files over GFDI. */
    override fun canSync(device: BleSensorDevice): Boolean = device.isGarmin

    /**
     * The held link's owner for [device], backed by this service's stores.
     * [onFullSyncNeeded] stays with the caller, which guards against overlapping syncs.
     */
    fun heldSyncOwner(device: BleSensorDevice, onFullSyncNeeded: () -> Unit): GarminHeldSyncOwner =
        object : GarminHeldSyncOwner {
            override fun alreadySyncedKeys(): Set<String> = stateStore.syncedFileKeys(device.id)

            override suspend fun keep(file: GarminDownloadedFile) {
                fileStore.save(file, now = Instant.now(), deviceId = device.id)
            }

            override fun imported(files: List<GarminDownloadedFile>) {
                if (files.isNotEmpty()) importAnnouncedFiles(device, files)
            }

            override fun needsFullSync() = onFullSyncNeeded()
        }

    private fun importAnnouncedFiles(
        device: BleSensorDevice,
        files: List<GarminDownloadedFile>,
    ) {
        rebuildScope.launch {
            try {
                // Nobody waits on this run: a workout that did not land stays pending, and the
                // next sync's import of the saved files says what became of it.
                val result = downloadImport.import(device.id, files)
                bleDeviceRepository.markSynced(device.id, Instant.now())
                traces.of(device.address).add(GarminSyncTrace.HELD, "imported files=${files.size} ${result.traceLine()}")
                GarminLog.log(
                    "[GARMIN-COMPANION] imported ${files.size} filtered file(s), " +
                        "${result.retry.size} workout(s) left for the next sync",
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                GarminLog.log("[GARMIN-COMPANION] filtered import failed: $error")
                traces.of(device.address).add(GarminSyncTrace.HELD, "import failed ${error::class.java.simpleName}")
            }
        }
    }

    override suspend fun sync(
        device: BleSensorDevice,
        trigger: SyncTrigger,
        onProgress: ((DeviceSyncProgress) -> Unit)?,
    ): DeviceSyncResult = syncMutex.withLock {
        val trace = traces.of(device.address)
        trace.add(GarminSyncTrace.SYNC, "start ${trigger.name.lowercase(Locale.ROOT)}")
        syncSerially(device, if (trigger == SyncTrigger.REQUESTED) REQUESTED_LINGER else Duration.ZERO, onProgress)
            .also { trace.add(GarminSyncTrace.SYNC, "result ${it.traceLine()}") }
    }

    private suspend fun syncSerially(
        device: BleSensorDevice,
        listenAfter: Duration,
        onProgress: ((DeviceSyncProgress) -> Unit)?,
    ): DeviceSyncResult {
        // Files a run saved but never imported: a crash, an import that threw, a workout that did
        // not land, the held link's batch. The watch has archived them, so this is their only way
        // in. Before the pull, so their keys are recorded before the listing is filtered and they
        // are not fetched twice.
        val pending = try {
            importPendingFiles(device)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // The write path is down. Pulling more now would only queue more behind it.
            GarminLog.log("[GARMIN-SYNC] pending import failed: $error")
            return failed(error)
        }

        val pull = try {
            radioLeases.withRadioLease(device.address, RadioLeaseOwner.SYNC) {
                radio.pull(device, listenAfter, onProgress)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: RadioLeaseBusyException) {
            GarminLog.log("[GARMIN-SYNC] radio busy: ${error.holder}")
            return DeviceSyncResult.Failed(SyncFailure.RadioBusy)
        } catch (error: Exception) {
            GarminLog.log("[GARMIN-SYNC] failed: $error")
            return failed(error)
        }

        val downloaded = pull.files
        var activities = GarminActivityImportResult()
        if (downloaded.isNotEmpty()) {
            try {
                // Records the keys after the import, so a run that died mid-import downloads again.
                activities = downloadImport.import(device.id, downloaded)
                traces.of(device.address).add(GarminSyncTrace.SYNC, "imported files=${downloaded.size} ${activities.traceLine()}")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // Reaching here means the write path itself is unavailable.
                GarminLog.log("[GARMIN-SYNC] import failed: $error")
                // Nothing reached Health Connect, so the next run must fetch again.
                return failed(error)
            }
        }

        // What became of the saved files is said with the rest: a workout that keeps failing
        // must not pass for synced.
        activities = pending + activities
        // Drinks the hydration widget logged that still wait for Health Connect: a grant given
        // since lets them in, and one still missing is named with the rest.
        val hydrationWithheld = hydration.retryPending(device).withheld
        val done = outcome(downloaded.size, activities, hydrationWithheld, pull.notTransferred)
        val incompleteReason = pull.incompleteReason
        if (incompleteReason != null) {
            // The reason is the link's own account, for the log; the screen says "part-way".
            GarminLog.log("[GARMIN-SYNC] interrupted after ${downloaded.size} file(s): $incompleteReason")
            return DeviceSyncResult.Failed(SyncFailure.Interrupted, partial = done.takeIf { downloaded.isNotEmpty() })
        }

        bleDeviceRepository.markSynced(device.id, Instant.now())
        // Saying "synced" here hid workouts that never reached Health Connect.
        if (activities.failedWrites.isNotEmpty()) return DeviceSyncResult.Failed(SyncFailure.NotSaved, partial = done)
        return done
    }

    /**
     * What a run wrote and left out, said the way every integration says it. A workout waiting
     * for a grant, or one the app could not read, stays pending on the phone, so the next sync
     * after the grant, or the first one after an update that reads it, writes it.
     */
    private fun outcome(
        files: Int,
        activities: GarminActivityImportResult,
        otherWithheld: Set<String>,
        notTransferred: Int,
    ) =
        DeviceSyncResult.Succeeded(
            written = mapOf(SyncTally.FILES to files),
            skipped = buildSet {
                val wellness = otherWithheld + activities.wellnessWithheldPermissions
                if (wellness.isNotEmpty()) add(SkippedSeries(HealthSeries.RECORDS, SkipReason.PERMISSION, wellness))
                if (activities.missingPermission.isNotEmpty()) {
                    add(SkippedSeries(HealthSeries.WORKOUTS, SkipReason.PERMISSION, activities.missingWritePermissions))
                }
                if (activities.unreadable.isNotEmpty()) add(SkippedSeries(HealthSeries.WORKOUTS, SkipReason.UNREADABLE))
                // The watch keeps a file it did not hand over, so the next sync asks for it again.
                if (notTransferred > 0) add(SkippedSeries(HealthSeries.RECORDS, SkipReason.NOT_TRANSFERRED))
                if (activities.withoutCaloriesForWantOfWeight > 0) {
                    add(SkippedSeries(HealthSeries.WORKOUT_ENERGY, SkipReason.NO_BODY_WEIGHT))
                }
            },
        )

    /**
     * Makes the watch at [address] alert and keeps the link open while it
     * does. Find is a toggle with a timeout; completing [cancelled] stops it.
     * Returns whether the watch accepted the request. Throws
     * [RadioLeaseBusyException] or [GarminGattClientException].
     */
    suspend fun findWatch(
        address: String,
        timeout: Duration = GarminFindMyWatch.defaultTimeout,
        cancelled: CompletableDeferred<Unit>? = null,
    ): Boolean = radioLeases.withRadioLease(address, RadioLeaseOwner.FIND) {
        radio.find(address, timeout, cancelled)
    }


    /**
     * Writes [bytes] to the watch as a new [type] file, on a link opened for
     * this one send. Never throws for a watch that is busy, away or unwilling:
     * the result says which.
     */
    suspend fun uploadFile(
        device: BleSensorDevice,
        type: GarminUploadFileType,
        bytes: ByteArray,
        onStage: (GarminSendStage) -> Unit = {},
    ): GarminSendFileResult {
        // The SYNC lease is shared with a sync, so the mutex is what keeps the two apart.
        if (!syncMutex.tryLock()) return GarminSendFileResult.SyncRunning
        return try {
            onStage(GarminSendStage.CONNECTING)
            withTimeoutOrNull(SEND_TIMEOUT) {
                radioLeases.withRadioLease(device.address, RadioLeaseOwner.SYNC) {
                    radio.upload(device, type, bytes, onStage)
                }
            } ?: GarminSendFileResult.NoAnswer
        } catch (error: CancellationException) {
            throw error
        } catch (error: RadioLeaseBusyException) {
            GarminSendFileResult.Busy(error.holder)
        } catch (error: Exception) {
            GarminLog.log("[GARMIN-SEND] could not reach the watch: $error")
            GarminSendFileResult.Unreachable
        } finally {
            syncMutex.unlock()
        }
    }




    /**
     * Imports what [GarminFileStore.pending] holds for [device] and returns what became of it,
     * for the run's outcome. Throws when the write path is down.
     */
    private suspend fun importPendingFiles(device: BleSensorDevice): GarminActivityImportResult {
        val pending = fileStore.pending(device.id)
        if (pending.isEmpty()) return GarminActivityImportResult()
        GarminLog.log("[GARMIN-SYNC] importing ${pending.size} file(s) an earlier run saved but never imported")
        return downloadImport.import(device.id, pending).also {
            traces.of(device.address).add(GarminSyncTrace.SYNC, "imported kept files=${pending.size} ${it.traceLine()}")
        }
    }

    /** What an import made of the workouts among its files, as counts. */
    private fun GarminActivityImportResult.traceLine(): String =
        "workouts written=$written unreadable=${unreadable.size} noGrant=${missingPermission.size} " +
            "failed=${failedWrites.size}"

    /** How a run ended, as its type: a failure's own text can be an exception's. */
    private fun DeviceSyncResult.traceLine(): String = when (this) {
        is DeviceSyncResult.Succeeded -> "ok"
        is DeviceSyncResult.Failed -> "failed ${failure::class.java.simpleName}"
    }

    /** The cause as a type: a missing grant or a paused sync is not a link that failed. */
    private fun failed(error: Throwable): DeviceSyncResult.Failed = DeviceSyncResult.Failed(
        when {
            error.isPermissionFailure() -> SyncFailure.HealthConnectPermission
            error.isHealthConnectRateLimit() -> SyncFailure.RateLimited
            error is HealthConnectSyncDisabledException -> SyncFailure.SyncPaused
            error is GarminGattClientException -> SyncFailure.Unreachable
            else -> SyncFailure.Unknown(error)
        },
    )


    private companion object {
        /** A whole-send safety net: handover, handshake and a small file fit well inside. */
        val SEND_TIMEOUT = 45.seconds

        /**
         * How long a requested sync holds the link after the pull. The watch runs its own
         * errands (weather) seconds after the link comes up; a background one does not wait.
         */
        val REQUESTED_LINGER = 20.seconds

    }
}
