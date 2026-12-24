package tech.mmarca.openwatch.devices.huawei

import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import tech.mmarca.healthcalculations.insights.HeartRateZoneBasis
import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.openwatch.data.repository.contract.BodyProfileRepository
import tech.mmarca.openwatch.devices.core.heartRateZoneBasis
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/**
 * Tells a band OpenWatch's heart rate zones on each held link: the same five the Garmin and
 * Wear OS watches get, from the same basis ([heartRateZoneBasis]: the body profile, else the
 * highest heart rate of the year and the latest night's resting rate). A Health Connect read that
 * fails leaves the profile alone to decide; with no basis at all nothing is sent and the band
 * keeps its own.
 *
 * Zone 1, very light, has no lower bound: it starts at the resting rate where one is known, and
 * at 1 bpm otherwise, which is the least the band takes as set.
 */
@Singleton
class HuaweiZoneRelay internal constructor(
    private val store: HuaweiStore,
    private val healthConnect: HealthConnectReads,
    private val bodyProfile: BodyProfileRepository,
    private val clock: () -> Instant,
    private val zone: () -> ZoneId,
) : HuaweiBandListener {

    @Inject
    constructor(store: HuaweiStore, healthConnect: HealthConnectReads, bodyProfile: BodyProfileRepository) :
        this(store, healthConnect, bodyProfile, Instant::now, ZoneId::systemDefault)

    private val log = HuaweiLog
    private var messages = 0

    override fun handles(packet: HuaweiPacket): Boolean = false

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) = Unit

    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        val capabilities = store.capabilities(device.id)
        if (!HuaweiHeartRateZones.available(capabilities)) return
        val zones = zones() ?: return log.log("zones: no basis, none sent")
        val method = if (zones.restingBpm != null) "reserve" else "maximum"
        if (HuaweiHeartRateZones.overTrack(capabilities)) {
            val p2p = HuaweiP2P(link)
            if (p2p.ping(HuaweiHeartRateZones.TRACK_PACKAGE) != HuaweiP2P.LISTENING) return log.log("zones: the band's health app did not answer")
            p2p.send(
                HuaweiHeartRateZones.TRACK_MODULE,
                HuaweiHeartRateZones.TRACK_PACKAGE,
                HuaweiHeartRateZones.LOCAL_FINGERPRINT,
                HuaweiHeartRateZones.TRACK_FINGERPRINT,
                HuaweiHeartRateZones.trackMessage(zones, nextMessage()),
            )
            log.log("zones: sent over P2P, by the heart rate $method")
        } else {
            val setting = HuaweiHeartRateZones.setting(zones, capabilities)
            try {
                link.request(setting.serviceId, setting.commandId, setting.body)
                log.log("zones: sent, by the heart rate $method")
            } catch (_: HuaweiTimeoutException) {
                log.log("zones: not answered")
            }
        }
    }

    /** OpenWatch's zones as the band takes them; null with no basis. */
    private suspend fun zones(): HuaweiZones? {
        val profile = bodyProfile.declared()
        val now = clock()
        val basis: HeartRateZones.Basis = try {
            healthConnect.heartRateZoneBasis(profile, now, zone())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log.log("zones: Health Connect not read: ${error::class.simpleName}")
            HeartRateZoneBasis.of(profile, now.atZone(zone()).toLocalDate())
        } ?: return null
        val resting = basis.restingBpm?.takeIf { it < basis.maxBpm }
        return HuaweiZones(basis.boundsBpm.map { it.coerceAtLeast(1) }, basis.maxBpm, resting)
    }

    @Synchronized
    private fun nextMessage(): Int {
        messages = (messages + 1) % MESSAGE_LIMIT
        return messages
    }

    private companion object {
        const val MESSAGE_LIMIT = 1_000_000
    }
}
