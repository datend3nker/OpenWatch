package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What the band's icon app said: a size it wants an app's icon in, that it has the icon, or that it is done with the app. */
public class HuaweiIconAsk(
    public val code: Int,
    public val width: Int,
    public val height: Int,
) {
    /** The band wants the icon in [width] x [height]: one of its three sizes. */
    public val wantsSize: Boolean get() = code in HuaweiAppIcons.SIZES && width > 0 && height > 0

    /** The band has the app's icon, already or now. */
    public val done: Boolean get() = code == HuaweiAppIcons.HAS_IT || code == HuaweiAppIcons.FINISHED
}

/**
 * The icon a band shows beside an app's notifications (newer abilities' bit [BIT], which also
 * has a notification carry its icon's time). The phone offers an app over P2P, by package name,
 * label and a hash of its package and version; the band asks for the icon in each size it wants,
 * one at a time, each sent as a file (service 0x28) to its icon app and confirmed, then says it
 * is done; an app whose icon it already has is answered at once. As Huawei Health 17 did with a
 * Band 11 (a capture of 2026-12-20): 152, then 60, then 40 pixels square.
 */
public object HuaweiAppIcons {
    public const val MODULE: String = "hw.unitedevice.notificationpushapp"
    public const val BAND_APP: String = "in.huawei.NotificationAppIcon"
    public const val LOCAL_FINGERPRINT: String = "UniteDeviceManagement"
    public const val BAND_FINGERPRINT: String = "SystemApp"
    public const val BIT: Int = 77

    /** The codes of the band's asks: an icon of its first, second or third size; it has the icon; done with the app. */
    public val SIZES: IntRange = 10001..10003
    public const val HAS_IT: Int = 10004
    public const val FINISHED: Int = 10005

    private const val ASK = 6001
    private const val ANSWER = 6002
    private const val OFFER = 10000

    /** What the phone says of an icon it cannot give: no icon for the app, or a size it cannot make. */
    public const val NO_ICON: Int = 10009
    public const val NO_SIZE: Int = 10010

    /** A size sent: the ask's code, moved past the asks'. */
    private const val SENT_OFFSET = 5

    private const val HEADER = 0x2345
    private const val PIXELS_ARGB = 0x8888.toShort()

    /** A run of at least this many equal pixels goes as one: the marker, the pixel, the count. */
    private const val RUN_MARKER = 0x23456789
    private const val SHORTEST_RUN = 4

    public val TARGET: HuaweiUploadTarget = HuaweiUploadTarget(MODULE, BAND_APP, LOCAL_FINGERPRINT, BAND_FINGERPRINT)

    /** The bit and P2P; not the file service, which is not one a band is asked about, as the vendor's app does not ask it. */
    public fun available(capabilities: HuaweiCapabilities): Boolean =
        capabilities.expands(BIT) && capabilities.supports(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND)

    /** The hash the band keeps an icon under: of the package and its version, so a new version is offered again. */
    public fun hash(packageName: String, versionCode: Long): String = "%08x".format((packageName + versionCode).hashCode())

    public fun offer(packageName: String, label: String, hash: String): ByteArray =
        message(ASK, linkedMapOf("appInfoHash" to hash, "appPkgName" to packageName, "appName" to label, "retCode" to OFFER))

    /** Says the size the band asked for with [code] was sent, so it asks for the next. */
    public fun sent(packageName: String, hash: String, code: Int): ByteArray = answer(packageName, hash, code + SENT_OFFSET)

    /** Says the icon cannot be given ([NO_ICON] or [NO_SIZE]). */
    public fun answer(packageName: String, hash: String, code: Int): ByteArray =
        message(ANSWER, linkedMapOf("appPkgName" to packageName, "retCode" to code, "appInfoHash" to hash))

    /** The band's ask in [data]; null for anything else. */
    public fun ask(data: ByteArray): HuaweiIconAsk? {
        val message = runCatching { HuaweiJson.parseObject(data.toString(Charsets.UTF_8)) }.getOrNull() ?: return null
        if ((message["msgType"] as? Long)?.toInt() != ASK) return null
        val body = message["msgBody"] as? Map<*, *> ?: return null
        val code = (body["retCode"] as? Long)?.toInt() ?: return null
        return HuaweiIconAsk(code, (body["iconWidth"] as? Long)?.toInt() ?: 0, (body["iconHeight"] as? Long)?.toInt() ?: 0)
    }

    /** The file of the icon's size asked for with [code], named as the band's icon app expects. */
    public fun file(packageName: String, hash: String, code: Int, icon: ByteArray): HuaweiUploadFile =
        HuaweiUploadFile("${hash}_${packageName.replace(".", "")}_${code - SIZES.first + 1}.bin", HuaweiFileUpload.FIRMWARE_OR_DATA, icon, target = TARGET)

    /**
     * [pixels] (ARGB, a row after another) as the band reads an icon: a header with the size,
     * then each pixel as a little-endian ARGB word, a run of [SHORTEST_RUN] or more equal ones as
     * a marker, the pixel and the count.
     */
    public fun encode(width: Int, height: Int, pixels: IntArray): ByteArray {
        require(pixels.size == width * height) { "the pixels are not the size's" }
        val out = ByteBuffer.allocate(8 + pixels.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        out.putShort(HEADER.toShort()).putShort(PIXELS_ARGB).putShort(width.toShort()).putShort(height.toShort())
        var at = 0
        while (at < pixels.size) {
            var run = 1
            while (at + run < pixels.size && pixels[at + run] == pixels[at]) run++
            if (run < SHORTEST_RUN) {
                repeat(run) { out.putInt(pixels[at]) }
            } else {
                out.putInt(RUN_MARKER).putInt(pixels[at]).putInt(run)
            }
            at += run
        }
        return out.array().copyOf(out.position())
    }

    private fun message(type: Int, body: Map<String, Any>): ByteArray =
        HuaweiJson.write(linkedMapOf("msgType" to type, "msgBody" to body)).toByteArray(Charsets.UTF_8)
}
