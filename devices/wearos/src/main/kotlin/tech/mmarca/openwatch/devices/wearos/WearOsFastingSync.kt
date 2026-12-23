package tech.mmarca.openwatch.devices.wearos

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.SharedFasting
import tech.mmarca.openwatch.devices.core.SharedFastingAction
import tech.mmarca.openwatch.devices.core.SharedFastingEvent
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.wearlink.WearLinkFasting

/**
 * The fasting timer between the phone and a watch ([SharedFasting], [WearLinkFasting]): first what
 * the wearer did on the watch is taken, then the plan goes over, so a plan never lands on a watch
 * ahead of an action the phone does not know yet. Runs with each sync, at once when the plan
 * changes, and when the phone is unlocked. An extra, like [WearOsPlanSync]: an old watch app takes
 * none of it and a failure is skipped.
 */
@Singleton
class WearOsFastingSync @Inject constructor(
    private val nodePort: WearOsNodePort,
    private val fasting: SharedFasting,
    private val devices: DeviceRegistry,
    @param:ApplicationScope private val appScope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
) {
    /** One exchange at a time, so a retry cannot put an older plan over a newer one. */
    private val exchanging = Mutex()

    /** Sends a changed plan to the watches at once; called once, when the app starts. */
    fun start() {
        (appScope + dispatchers.io).launch {
            fasting.changes.filterNotNull().conflate().collect { syncAll() }
        }
    }

    /** Every watch switched on, if an app ever shared a plan. */
    suspend fun syncAll() {
        if (fasting.plan() == null) return
        for (watch in devices.devices.filter { it.isWearOs && it.enabled }) sync(watch, DIRECT)
    }

    internal suspend fun sync(device: BleSensorDevice, retry: WearOsLinkRetry) = exchanging.withLock { exchange(device, retry) }

    private suspend fun exchange(device: BleSensorDevice, retry: WearOsLinkRetry) {
        try {
            val events = retry.run { nodePort.pullFastingEvents(device.address, device.bluetoothName) }
            if (!events.isNullOrEmpty()) {
                val taken = fasting.take(events.map { SharedFastingEvent(it.id, it.action.shared(), it.atMillis) })
                if (taken.isEmpty()) return
                nodePort.ackFastingEvents(device.address, device.bluetoothName, taken)
                WearOsLog.log("fasting: ${taken.size} actions taken")
            }
            // Read after the actions: a stop taken just now has emptied it.
            val plan = fasting.plan() ?: return
            val wire = WearLinkFasting.Plan(
                plan.windows.map { WearLinkFasting.Window(it.startMillis, it.endMillis) },
                plan.label,
                plan.mealReminderMillis,
                plan.drinkReminderMillis,
                plan.absorbedThroughMillis,
            )
            retry.run { nodePort.pushFasting(device.address, device.bluetoothName, wire) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WearOsLog.log("fasting: not exchanged: ${error.javaClass.simpleName}")
        }
    }

    private fun WearLinkFasting.Action.shared() = when (this) {
        WearLinkFasting.Action.START -> SharedFastingAction.START
        WearLinkFasting.Action.BREAK -> SharedFastingAction.BREAK
        WearLinkFasting.Action.STOP -> SharedFastingAction.STOP
    }

    private companion object {
        /** One try: outside a sync there is no budget to spend on a second. */
        val DIRECT = object : WearOsLinkRetry {
            override suspend fun <T> run(pull: suspend () -> T): T = pull()
        }
    }
}
