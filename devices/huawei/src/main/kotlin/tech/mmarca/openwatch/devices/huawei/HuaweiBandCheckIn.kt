package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/**
 * The band's clock set, its battery read and what it is (asking what it can do again after new
 * software): as soon as a link is up, and again at each sync. A band that refuses one
 * ([HuaweiRefusedException]) keeps what was read before, and fails nothing.
 */
@Singleton
class HuaweiBandCheckIn(
    private val store: HuaweiStore,
    private val registry: DeviceRegistry,
    private val now: () -> Instant,
    private val zone: () -> ZoneId,
) {
    @Inject
    constructor(store: HuaweiStore, registry: DeviceRegistry) : this(store, registry, Instant::now, ZoneId::systemDefault)

    private val log = HuaweiLog

    suspend fun run(device: BleSensorDevice, link: HuaweiLink) {
        val config = HuaweiDeviceConfig(link)
        refusable("clock") {
            val at = now()
            config.setClock(at.epochSecond, zone().rules.getOffset(at))
        }
        refusable("battery") {
            val battery = config.battery()
            battery.percent?.let { registry.updateBatteryLevel(device.id, it) }
            store.putCharging(device.id, battery.charging)
        }
        refusable("band info") {
            val info = config.bandInfo()
            store.putBandInfo(device.id, info)
            // The model and its software, as the vendor names them: nothing of this one band or its wearer.
            log.log("band: ${info.model}${info.name?.let { " ($it)" }.orEmpty()}, software ${info.softwareVersion}")
            if (store.capabilitiesSoftware(device.id) != info.softwareVersion) {
                store.putCapabilities(device.id, config.capabilities(), info.softwareVersion)
                log.log("capabilities asked again for new software")
            }
        }
    }

    private suspend fun refusable(what: String, ask: suspend () -> Unit) {
        try {
            ask()
        } catch (refused: HuaweiRefusedException) {
            log.log("the band refused its $what (${refused.code})")
        }
    }
}
