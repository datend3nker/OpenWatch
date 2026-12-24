package tech.mmarca.openwatch.devices.huawei

import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.RadioLeaseOwner

/** How sending a route ended, as the panel says it. */
enum class HuaweiRouteSend { SENT, NOT_A_ROUTE, REFUSED, NO_ANSWER }

/**
 * A GPX route sent to a band with a GPS, to follow in a workout ([HuaweiRouteUpload]), over a
 * session of its own. Only the number of points and how it ended reach the log, never the route
 * or its name.
 */
@Singleton
class HuaweiRouteService @Inject constructor(
    private val registry: DeviceRegistry,
    private val store: HuaweiStore,
    private val sessions: HuaweiSessions,
) {
    private val log = HuaweiLog

    fun available(deviceId: String): Boolean = HuaweiRouteUpload.available(store.capabilities(deviceId))

    /** Sends the route in [gpx], named as the file names it or else [defaultName]. Throws where the band cannot be reached. */
    suspend fun send(deviceId: String, gpx: String, defaultName: String): HuaweiRouteSend {
        val points = HuaweiGpx.points(gpx)
        if (points.size < 2) return HuaweiRouteSend.NOT_A_ROUTE
        val name = (HuaweiGpx.name(gpx) ?: defaultName).take(MAX_NAME)
        val device = registry.devices.firstOrNull { it.id == deviceId } ?: throw HuaweiNotPairedException()
        val outcome = try {
            sessions.open(device, RadioLeaseOwner.SETTINGS) { link -> HuaweiRouteUpload.send(link, store.capabilities(deviceId), name, points) }
        } catch (_: HuaweiUploadRefusedException) {
            HuaweiRouteOutcome.REFUSED
        }
        log.log("route: ${points.size} point(s), ${outcome.name.lowercase(Locale.ROOT)}")
        return when (outcome) {
            HuaweiRouteOutcome.SENT -> HuaweiRouteSend.SENT
            HuaweiRouteOutcome.REFUSED -> HuaweiRouteSend.REFUSED
            HuaweiRouteOutcome.NO_ANSWER -> HuaweiRouteSend.NO_ANSWER
            HuaweiRouteOutcome.EMPTY -> HuaweiRouteSend.NOT_A_ROUTE
        }
    }

    private companion object {
        /** A name longer than the band's route header holds is cut. */
        const val MAX_NAME = 64
    }
}
