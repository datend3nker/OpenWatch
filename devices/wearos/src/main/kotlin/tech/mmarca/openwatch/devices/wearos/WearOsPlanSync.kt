package tech.mmarca.openwatch.devices.wearos

import kotlinx.coroutines.CancellationException
import tech.mmarca.openwatch.devices.core.SharedPlan
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.wearlink.WearLinkPlans

/**
 * Hands the watch the workout plans the connected apps share ([SharedPlan], from OpenVitals over
 * OpenLink) after each sync (`PLAN_PUT`, `PLAN_KEEP`), so the watch can run one with the phone
 * out of reach. Every sync sends the whole list: the watch replaces its own, so a plan the person
 * removed is gone from the watch too. An extra, like [WearOsDaySync]: an old watch app takes none
 * and a failed push is skipped, and neither fails the sync.
 */
internal class WearOsPlanSync(
    private val nodePort: WearOsNodePort,
    private val plans: () -> List<SharedPlan>,
) {

    suspend fun sync(device: BleSensorDevice, retry: WearOsLinkRetry) {
        val shared = plans().map { WearLinkPlans.Plan(it.name, it.goal, it.exerciseType) }.filter { it.isValid }
        val sent = try {
            retry.run { nodePort.pushPlans(device.address, device.bluetoothName, shared) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WearOsLog.log("plans: not sent: ${error.javaClass.simpleName}")
            return
        }
        if (sent) WearOsLog.log("plans: ${shared.size} sent")
    }
}
