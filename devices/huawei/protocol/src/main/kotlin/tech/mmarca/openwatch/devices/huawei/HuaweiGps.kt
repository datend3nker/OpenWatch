package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What a band takes of a phone's location fix, as it says when asked. */
public data class HuaweiGpsSupport(
    val speed: Boolean = false,
    val distance: Boolean = false,
    val altitude: Boolean = false,
    /** The distance since the workout's first fix. */
    val totalDistance: Boolean = false,
    val latLon: Boolean = false,
    /** A position in China's datum, GCJ-02: a band working for a Chinese account, whose routes are in it too ([HuaweiChinaCoordinates]). */
    val mars: Boolean = false,
    val bearing: Boolean = false,
    val accuracy: Boolean = false,
)

/** One location fix of the phone's, as the band is sent it during its workout. */
public class HuaweiGpsFix(
    public val timeMillis: Long,
    public val latitude: Double,
    public val longitude: Double,
    /** Metres above sea level, or null. */
    public val altitude: Double? = null,
    /** Metres a second, or null. */
    public val speed: Float? = null,
    /** Degrees from north, or null. */
    public val bearing: Float? = null,
    /** Metres, or null. */
    public val accuracy: Float? = null,
)

/**
 * Service 0x18, the phone's GPS for a band's workout: the band asks the phone to start or stop
 * sending its location ([STATUS], answered "done"), says what it takes of a fix ([PARAMS]), and
 * is sent each fix ([DATA]) with the time it covers since the one before, the distance moved and
 * the distance since the first.
 *
 * At each connection the vendor's app tells the band whether the phone lends its GPS ([LENDS]),
 * then asks what the band takes of a fix. A band without GPS of its own offers an outdoor ride
 * only to a phone that lends it. The band then asks the phone's position ([POSITION_ASK]): the
 * vendor's app refused it while it had no location, and with one sent it ([POSITION]) two
 * seconds later. With a workout's start the band says it now uses the phone's GPS ([IN_USE]),
 * which the app only acknowledges. Seen in Bluetooth captures of the vendor's app with a Band 11,
 * a ride's start and a hundred fixes among them.
 */
public object HuaweiGps {
    public const val SERVICE: Int = 0x18
    public const val PARAMS: Int = 0x01
    public const val STATUS: Int = 0x02
    public const val DATA: Int = 0x03
    public const val LENDS: Int = 0x04
    public const val POSITION_ASK: Int = 0x06
    public const val POSITION: Int = 0x07
    public const val IN_USE: Int = 0x08

    private const val OK = 0x186A0

    /** The vendor's app's answer to [POSITION_ASK] while it had no location. */
    private const val NO_POSITION = 0x186A1

    public fun available(capabilities: HuaweiCapabilities): Boolean =
        capabilities.supports(SERVICE, STATUS) && capabilities.supports(SERVICE, DATA)

    /** Whether the band takes the phone's word on lending its GPS ([lends]). */
    public fun takesLending(capabilities: HuaweiCapabilities): Boolean = available(capabilities) && capabilities.supports(SERVICE, LENDS)

    /** Whether the phone lends its GPS to the band's workouts ([on]), in the vendor's app's words: all of it, or none. */
    public fun lends(on: Boolean): HuaweiTlv = huaweiTlv {
        byte(0x01, ALL)
        byte(0x02, if (on) 1 else 0)
    }

    /** The answer to the band asking the phone's position: none given, as the vendor's app answers without a location. */
    public fun noPosition(): HuaweiTlv = huaweiTlv { int(0x7F, NO_POSITION) }

    /**
     * The phone's position, found at [timeMillis], in answer to the band's ask: the time in
     * seconds, then the longitude and the latitude in the vendor's app's order.
     */
    public fun position(timeMillis: Long, latitude: Double, longitude: Double): HuaweiTlv = huaweiTlv {
        int(0x01, (timeMillis / MILLIS).toInt())
        bytes(0x03, littleEndian(longitude))
        bytes(0x02, littleEndian(latitude))
    }

    /** [degrees] to two decimals, about a kilometre: an approximate position goes no finer than that. */
    public fun roundedDegrees(degrees: Double): Double = Math.round(degrees * ROUNDING) / ROUNDING

    /** Whether the band asks the phone to start sending its location (else to stop). */
    public fun asksToStart(body: HuaweiTlv): Boolean = body.byte(0x01) == 1

    public fun ok(): HuaweiTlv = huaweiTlv { int(0x7F, OK) }

    public fun askParams(): HuaweiTlv = huaweiTlv { empty(0x81) }

    public fun support(body: HuaweiTlv): HuaweiGpsSupport {
        val bits = body.child(0x81)?.byte(0x02) ?: 0
        return HuaweiGpsSupport(
            speed = bits and 0x01 != 0,
            distance = bits and 0x02 != 0,
            altitude = bits and 0x04 != 0,
            totalDistance = bits and 0x08 != 0,
            latLon = bits and 0x10 != 0,
            mars = bits and 0x20 != 0,
            bearing = bits and 0x40 != 0,
            accuracy = bits and 0x80 != 0,
        )
    }

    /**
     * [fix] as the band takes it, with the time since [previous] (a second for the first),
     * [metresMoved] since it and [totalMetres] since the workout's first fix.
     */
    public fun data(fix: HuaweiGpsFix, previous: HuaweiGpsFix?, metresMoved: Float, totalMetres: Float, support: HuaweiGpsSupport): HuaweiTlv = huaweiTlv {
        val span = previous?.let { fix.timeMillis - it.timeMillis }?.takeIf { it > 0 } ?: DEFAULT_SPAN_MILLIS
        child(0x81) {
            child(0x82) {
                if (support.speed) fix.speed?.let { short(0x03, it.toInt()) }
                if (support.distance) int(0x04, metresMoved.toInt())
                if (support.altitude) fix.altitude?.let { short(0x05, it.toInt()) }
                if (support.totalDistance) int(0x06, totalMetres.toInt())
                int(0x07, ((fix.timeMillis - span) / MILLIS).toInt())
                int(0x08, (fix.timeMillis / MILLIS).toInt())
                if (support.latLon) {
                    bytes(0x09, littleEndian(fix.latitude))
                    bytes(0x0A, littleEndian(fix.longitude))
                }
                if (support.bearing) fix.bearing?.let { bytes(0x0D, littleEndian(it.toDouble())) }
                if (support.accuracy) fix.accuracy?.let { bytes(0x0E, littleEndian(it.toDouble())) }
            }
        }
    }

    /** A double as the band reads one: eight bytes, least significant first. */
    internal fun littleEndian(value: Double): ByteArray = ByteBuffer.allocate(Double.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).putDouble(value).array()

    private const val ALL = 0xFF
    private const val ROUNDING = 100.0
    private const val DEFAULT_SPAN_MILLIS = 1_000L
    private const val MILLIS = 1_000L
}
