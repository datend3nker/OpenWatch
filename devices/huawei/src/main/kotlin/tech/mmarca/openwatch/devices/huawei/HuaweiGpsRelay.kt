package tech.mmarca.openwatch.devices.huawei

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.domain.model.BleSensorDevice

/** Starts and stops what reads the phone's location: the GPS foreground service in the app, a fake in a test. */
interface HuaweiGpsDriver {
    fun start()

    fun stop()
}

/**
 * The phone's GPS for a band's workout. When a band whose switch is on ([HuaweiStore.phoneGps])
 * asks for it, the phone's location is read ([HuaweiGpsDriver], a foreground service) and each
 * fix sent to every band that asked, until each says stop or its link drops. Nothing is kept.
 *
 * At each link, and when the switch changes, the band is told whether the phone lends it its
 * GPS ([HuaweiGps.lends]), as the vendor's app tells it: a band without GPS of its own offers an
 * outdoor ride only then. Its ask for the phone's position, which follows, is answered as the
 * vendor's app answers it with a location ([HuaweiGps.position]): with the switch on, the
 * phone's position ([HuaweiPhonePosition]), precise as it is or else rounded to about a
 * kilometre; refused with the switch off or with none found.
 */
@Singleton
class HuaweiGpsRelay @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: HuaweiStore,
    private val driver: HuaweiGpsDriver,
    private val position: HuaweiPhonePosition,
    private val held: HuaweiHeldLinks,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val dispatchers: DispatcherProvider,
) : HuaweiBandListener {

    private val log = HuaweiLog

    private class Asking(val link: HuaweiLink, val support: HuaweiGpsSupport) {
        @Volatile
        var previous: HuaweiGpsFix? = null

        @Volatile
        var total: Float = 0f
    }

    private val asking = ConcurrentHashMap<String, Asking>()

    /** What each band takes of a fix, asked when it was told the phone lends its GPS: asked again at a workout's start if not. */
    private val supports = ConcurrentHashMap<String, HuaweiGpsSupport>()

    /** Whether the band said it takes the phone's GPS. */
    fun available(deviceId: String): Boolean = HuaweiGps.available(store.capabilities(deviceId))

    override fun handles(packet: HuaweiPacket): Boolean =
        packet.serviceId == HuaweiGps.SERVICE && packet.commandId in setOf(HuaweiGps.STATUS, HuaweiGps.POSITION_ASK, HuaweiGps.IN_USE)

    override suspend fun handle(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        when (packet.commandId) {
            // Finding a position may take seconds: the band's other messages are not kept waiting.
            HuaweiGps.POSITION_ASK -> scope.launch(dispatchers.io) { answerPosition(device.id, link) }
            HuaweiGps.IN_USE -> link.send(HuaweiGps.SERVICE, HuaweiGps.IN_USE, HuaweiGps.ok())
            else -> askedTo(device, link, packet)
        }
    }

    private suspend fun answerPosition(deviceId: String, link: HuaweiLink) {
        val fix = if (store.phoneGps(deviceId)) position.find() else null
        try {
            if (fix == null) {
                link.send(HuaweiGps.SERVICE, HuaweiGps.POSITION_ASK, HuaweiGps.noPosition())
                log.log("gps: the band asks the phone's position, none given (${if (store.phoneGps(deviceId)) "none found" else "switch off"})")
                return
            }
            val latitude = if (fix.precise) fix.latitude else HuaweiGps.roundedDegrees(fix.latitude)
            val longitude = if (fix.precise) fix.longitude else HuaweiGps.roundedDegrees(fix.longitude)
            link.send(HuaweiGps.SERVICE, HuaweiGps.POSITION, HuaweiGps.position(fix.timeMillis, latitude, longitude))
            log.log("gps: the band asks the phone's position, sent ${if (fix.precise) "as found" else "rounded"}")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            log.log("gps: the band's ask for the position not answered: ${error::class.simpleName}")
        }
    }

    private suspend fun askedTo(device: BleSensorDevice, link: HuaweiLink, packet: HuaweiPacket) {
        link.send(HuaweiGps.SERVICE, HuaweiGps.STATUS, HuaweiGps.ok())
        if (!HuaweiGps.asksToStart(packet.tlv())) {
            stopFor(device.id)
            return
        }
        if (!lends(device.id)) {
            log.log("gps: the band asks, but the phone's GPS is ${if (permitted()) "off for it" else "not permitted"}")
            return
        }
        val support = supports[device.id] ?: askSupport(link).also { supports[device.id] = it }
        val first = asking.isEmpty()
        asking[device.id] = Asking(link, support)
        log.log("gps: the band's workout asks for the phone's location")
        if (first) driver.start()
    }

    /** Tells the band whether the phone lends its GPS, then waits out the link: a dropped link asks for no more fixes. */
    override suspend fun whileHeld(device: BleSensorDevice, link: HuaweiLink) {
        try {
            try {
                tell(device.id, link)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // A band that does not answer is told again at its next link; its workouts are still served.
                log.log("gps: the band not told: ${error::class.simpleName}")
            }
            awaitCancellation()
        } finally {
            supports.remove(device.id)
            if (asking[device.id]?.link === link) stopFor(device.id)
        }
    }

    /** The band's switch, or the location permission, changed: the band held now is told at once, another at its next link. */
    fun switched(deviceId: String) {
        scope.launch(dispatchers.io) {
            val link = held.linkFor(deviceId) ?: return@launch
            runCatching { tell(deviceId, link) }.onFailure { log.log("gps: the band not told: ${it::class.simpleName}") }
        }
    }

    private suspend fun tell(deviceId: String, link: HuaweiLink) {
        if (!HuaweiGps.takesLending(store.capabilities(deviceId))) return
        val on = lends(deviceId)
        val answer = link.request(HuaweiGps.SERVICE, HuaweiGps.LENDS, HuaweiGps.lends(on))
        log.log("gps: the band told the phone ${if (on) "lends" else "does not lend"} its GPS, code ${answer.tlv().int(STATUS)}")
        if (on) supports[deviceId] = askSupport(link)
    }

    private suspend fun askSupport(link: HuaweiLink): HuaweiGpsSupport =
        HuaweiGps.support(link.request(HuaweiGps.SERVICE, HuaweiGps.PARAMS, HuaweiGps.askParams()).tlv())

    private fun lends(deviceId: String): Boolean = store.phoneGps(deviceId) && permitted()

    /** A fix of the phone's, sent to every band that asked for one. */
    fun onFix(fix: HuaweiGpsFix) {
        if (asking.isEmpty()) {
            driver.stop()
            return
        }
        for ((_, band) in asking) {
            val previous = band.previous
            val moved = previous?.let { metresBetween(it, fix) } ?: 0f
            band.previous = fix
            band.total += moved
            val total = band.total
            scope.launch(dispatchers.io) {
                runCatching { band.link.send(HuaweiGps.SERVICE, HuaweiGps.DATA, HuaweiGps.data(fix, previous, moved, total, band.support)) }
            }
        }
    }

    private fun stopFor(deviceId: String) {
        if (asking.remove(deviceId) != null) log.log("gps: the band's workout no longer asks")
        if (asking.isEmpty()) driver.stop()
    }

    private fun permitted(): Boolean = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val STATUS = 0x7F
        const val EARTH_RADIUS_METRES = 6_371_000.0

        /** The great-circle distance between two fixes, in metres. */
        fun metresBetween(from: HuaweiGpsFix, to: HuaweiGpsFix): Float {
            val lat1 = Math.toRadians(from.latitude)
            val lat2 = Math.toRadians(to.latitude)
            val dLat = lat2 - lat1
            val dLon = Math.toRadians(to.longitude - from.longitude)
            val a = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
            return (2 * EARTH_RADIUS_METRES * asin(sqrt(a))).toFloat()
        }
    }
}
