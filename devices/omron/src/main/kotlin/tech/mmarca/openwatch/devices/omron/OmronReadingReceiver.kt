package tech.mmarca.openwatch.devices.omron

import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider

/**
 * Where the system delivers a monitor's advertisement once its counter moved, with the app
 * open or not. It only unpacks it: what follows is [OmronReadingWatch]'s, off the main thread,
 * and takes no longer than queueing a sync.
 */
@AndroidEntryPoint
class OmronReadingReceiver : BroadcastReceiver() {

    @Inject lateinit var watch: OmronReadingWatch

    @Inject lateinit var dispatchers: DispatcherProvider

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        // A scan the system gave up on carries an error and no results. The worker sets it up again.
        val results = IntentCompat.getParcelableArrayListExtra(
            intent,
            BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT,
            ScanResult::class.java,
        )
        if (results.isNullOrEmpty()) return
        val heard = results.mapNotNull { result ->
            val data = result.scanRecord?.getManufacturerSpecificData(OmronGatt.COMPANY_ID) ?: return@mapNotNull null
            OmronHeard(address = result.device.address, data = data)
        }
        if (heard.isEmpty()) return
        val pendingResult = goAsync()
        scope.launch(dispatchers.io) {
            try {
                watch.onHeard(heard)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
