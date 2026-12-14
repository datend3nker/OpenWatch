package tech.mmarca.openwatch.devices.omron

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.devices.core.ManufacturerDataFilter
import tech.mmarca.openwatch.devices.core.ble.BleScanState
import tech.mmarca.openwatch.devices.core.ble.BleScanner

/**
 * The system's half of listening for a monitor's new reading: the scan, and the work that
 * sets it up again. A port, so what decides when to listen ([OmronReadingWatch]) is tested
 * without a radio.
 */
interface OmronReadingScan {

    /**
     * Has the system deliver what passes one of [filters] to [OmronReadingReceiver], in place
     * of what it listened for before; with none, it stops listening. Null when there is
     * nothing to listen for. Never throws.
     */
    fun listen(filters: List<ManufacturerDataFilter>): BleScanState?

    /**
     * Whether the listening is set up again now and then: a reboot, or Bluetooth going off and
     * on, drops the scan, and no broadcast tells a closed app that Bluetooth is back.
     */
    fun keepUp(on: Boolean)
}

/**
 * The system scan handed a `PendingIntent` ([BleScanner.startBackgroundOnManufacturerData]):
 * it outlives the process, the Bluetooth chip matches the filters, and the system starts
 * [OmronReadingReceiver] for what passes. Nothing here connects, so no radio lease is taken.
 */
@Singleton
class SystemOmronReadingScan @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val scanner: BleScanner,
) : OmronReadingScan {

    override fun listen(filters: List<ManufacturerDataFilter>): BleScanState? {
        if (filters.isEmpty()) {
            scanner.stopBackground(pendingIntent())
            return null
        }
        return scanner.startBackgroundOnManufacturerData(OmronGatt.COMPANY_ID, filters, pendingIntent())
    }

    override fun keepUp(on: Boolean) {
        val workManager = WorkManager.getInstance(context)
        if (on) {
            workManager.enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<OmronReadingWatchWorker>(SET_UP_AGAIN_MINUTES, TimeUnit.MINUTES).build(),
            )
        } else {
            workManager.cancelUniqueWork(WORK_NAME)
        }
    }

    /** Explicit, so only this app's receiver gets it. Mutable, because the system adds the results. */
    private fun pendingIntent(): PendingIntent {
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, OmronReadingReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or mutable,
        )
    }

    private companion object {
        const val REQUEST_CODE = 0x020E

        /** The work's name is stored by WorkManager: do not rename it. */
        const val WORK_NAME = "omron-reading-watch"

        /** As the scale's listener: a scan lost overnight is back before the morning's reading is old. */
        const val SET_UP_AGAIN_MINUTES = 30L
    }
}
