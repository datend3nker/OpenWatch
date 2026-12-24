package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How sending a route to the band ended. */
public enum class HuaweiRouteOutcome { SENT, REFUSED, NO_ANSWER, EMPTY }

/**
 * A route to follow, sent to a band with a GPS (newer ability [BIT]) as the vendor's app sends one,
 * over P2P to the band's fitness app: the route's name in a sub-message, which the band answers with
 * whether it takes one and how many points at most; then the route ([HuaweiRouteTrack]) as a file to
 * that app, in a sub-message of its own, which the band answers once it has it. The second version,
 * with heights, goes to a band with ability [V2_BIT].
 */
public object HuaweiRouteUpload {
    public const val MODULE: String = "hw.unitedevice.fitness"
    public const val BAND_APP: String = "in.huawei.fitness"
    public const val LOCAL_FINGERPRINT: String = "UniteDeviceManagement"
    public const val BAND_FINGERPRINT: String = "SystemApp"
    public const val BIT: Int = 70
    public const val V2_BIT: Int = 216

    private const val OFFER = 5
    private const val ROUTE = 6
    private const val TAKEN = 1
    private const val FILE_NAME = "byte.bin"

    /** The fewest points a route keeps, whatever the band says. */
    private const val MIN_POINTS = 200

    /** How long the band may take to file a route it has whole. */
    private val FILED_WAIT: Duration = 30.seconds

    private val TARGET = HuaweiUploadTarget(MODULE, BAND_APP, LOCAL_FINGERPRINT, BAND_FINGERPRINT)

    public fun available(capabilities: HuaweiCapabilities): Boolean =
        capabilities.expands(BIT) && capabilities.supports(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND)

    /** The route's id on the band: a hash of its name, as the vendor's app makes it. */
    public fun id(name: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(name.toByteArray(Charsets.UTF_8)))

    public fun offer(name: String, messageId: Int): ByteArray =
        HuaweiP2PSubMessage.encode(OFFER, messageId, huaweiTlv { string(0x05, name) }.encode())

    /** The band's answer to an offer: the most points it takes, or null where it declined or the answer does not read. */
    public fun pointsTaken(answer: ByteArray): Int? {
        val message = HuaweiP2PSubMessage.decode(answer)?.takeIf { it.type == OFFER && it.body.size >= 4 } ?: return null
        val body = ByteBuffer.wrap(message.body).order(ByteOrder.LITTLE_ENDIAN)
        if (body.int != TAKEN) return null
        return if (body.remaining() >= 4) body.int else 0
    }

    public fun file(route: ByteArray, messageId: Int): HuaweiUploadFile =
        HuaweiUploadFile(FILE_NAME, HuaweiFileUpload.FIRMWARE_OR_DATA, HuaweiP2PSubMessage.encode(ROUTE, messageId, route), target = TARGET)

    /** Whether the band's answer to the file says it filed the route. */
    public fun filed(answer: ByteArray): Boolean {
        val message = HuaweiP2PSubMessage.decode(answer)?.takeIf { it.type == ROUTE && it.body.size >= 4 } ?: return false
        return ByteBuffer.wrap(message.body).order(ByteOrder.LITTLE_ENDIAN).int == TAKEN
    }

    /** Sends the route [name] of [points] to the band on [link]. */
    public suspend fun send(link: HuaweiLink, capabilities: HuaweiCapabilities, name: String, points: List<HuaweiTrackPoint>): HuaweiRouteOutcome {
        val p2p = HuaweiP2P(link)
        val answer = p2p.request(MODULE, BAND_APP, LOCAL_FINGERPRINT, BAND_FINGERPRINT, offer(name, HuaweiP2PSubMessage.nextNumber()))
            ?: return HuaweiRouteOutcome.NO_ANSWER
        val most = pointsTaken(answer) ?: return HuaweiRouteOutcome.REFUSED
        val route = HuaweiRouteTrack(name, id(name), points, v2 = capabilities.expands(V2_BIT)).encode(maxOf(most, MIN_POINTS))
        if (route.isEmpty()) return HuaweiRouteOutcome.EMPTY
        val filed = p2p.dataAround(BAND_APP, FILED_WAIT) {
            HuaweiFileUpload(link).upload(file(route, HuaweiP2PSubMessage.nextNumber()))
        }
        return when {
            filed == null -> HuaweiRouteOutcome.NO_ANSWER
            filed(filed) -> HuaweiRouteOutcome.SENT
            else -> HuaweiRouteOutcome.REFUSED
        }
    }
}

/**
 * A GPX file's route: the points of its first track, or of its first route where it has no track,
 * with their heights where given, and its name. Read by pattern, not by a full XML parser: a GPX
 * file is regular enough, and a point that does not read is passed over.
 */
public object HuaweiGpx {
    private val track = Regex("<trk\\b.*?</trk>", RegexOption.DOT_MATCHES_ALL)
    private val route = Regex("<rte\\b.*?</rte>", RegexOption.DOT_MATCHES_ALL)
    private val point = Regex("<(trkpt|rtept)\\b([^>]*?)(/>|>(.*?)</\\1>)", RegexOption.DOT_MATCHES_ALL)
    private val latitude = Regex("\\blat\\s*=\\s*[\"']([-+0-9.eE]+)[\"']")
    private val longitude = Regex("\\blon\\s*=\\s*[\"']([-+0-9.eE]+)[\"']")
    private val elevation = Regex("<ele>\\s*([-+0-9.eE]+)\\s*</ele>")
    private val name = Regex("<name>\\s*(.*?)\\s*</name>", RegexOption.DOT_MATCHES_ALL)

    public fun points(gpx: String): List<HuaweiTrackPoint> {
        val part = track.find(gpx)?.value ?: route.find(gpx)?.value ?: return emptyList()
        return point.findAll(part).mapNotNull { match ->
            val attributes = match.groupValues[2]
            val lat = latitude.find(attributes)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            val lon = longitude.find(attributes)?.groupValues?.get(1)?.toDoubleOrNull() ?: return@mapNotNull null
            HuaweiTrackPoint(lat, lon, elevation.find(match.groupValues[4])?.groupValues?.get(1)?.toDoubleOrNull())
        }.toList()
    }

    /** The name of the first track or route, or of the file; null without one. */
    public fun name(gpx: String): String? {
        val part = track.find(gpx)?.value ?: route.find(gpx)?.value ?: gpx
        val inPart = name.find(part.substringBefore("<trkseg").substringBefore("<rtept"))?.groupValues?.get(1)
        return (inPart ?: name.find(gpx)?.groupValues?.get(1))?.let(::unescape)?.takeIf(String::isNotBlank)
    }

    private fun unescape(text: String): String =
        text.removePrefix("<![CDATA[").removeSuffix("]]>")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}
