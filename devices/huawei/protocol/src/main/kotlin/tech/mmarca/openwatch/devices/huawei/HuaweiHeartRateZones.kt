package tech.mmarca.openwatch.devices.huawei

/**
 * The heart rate zones a band is told: the lowest bpm of each of the five, zone 1 first, the
 * maximum they come from and, where known, the resting rate. With a resting rate they are the
 * band's heart rate reserve zones, else its maximum heart rate zones. The band warns in a
 * workout above [maxBpm].
 */
public class HuaweiZones(public val lowerBpm: List<Int>, public val maxBpm: Int, public val restingBpm: Int?) {
    init {
        require(lowerBpm.size == 5) { "five zones" }
    }
}

/**
 * Telling a band its heart rate zones, as the vendor's app does. A band with the "track" ability
 * (expand bit [TRACK_BIT], the GT 4 and the Band 11) takes them over P2P, from the phone module
 * [TRACK_MODULE] to its health app [TRACK_PACKAGE], in a sub-message ([trackMessage]) holding
 * every posture's zones by every method, laid out as Huawei Health sent them in a capture of
 * 2026-12-20; an older band in a fitness setting, the extended one where it has it ([setting]),
 * as the band takes it.
 *
 * OpenWatch has one set of zones: every posture (upright, sitting, swimming, other) gets them,
 * by the maximum and, with a resting rate, by the reserve, the method byte saying which the band
 * uses. A slot no method of OpenWatch's fills (the lactate threshold's always, the reserve's
 * without a resting rate) carries the band's own defaults from the same maximum, as the vendor's
 * app fills it: never chosen, only there. Every bpm is kept under [MAX_VALUE], which the band takes.
 */
public object HuaweiHeartRateZones {
    public const val TRACK_BIT: Int = 0x36
    public const val TRACK_MODULE: String = "hw.unitedevice.track"
    public const val TRACK_PACKAGE: String = "hw.watch.health.p2p"
    public const val TRACK_FINGERPRINT: String = "SystemApp"
    public const val LOCAL_FINGERPRINT: String = "UniteDeviceManagement"

    private const val FITNESS = 0x07
    private const val SIMPLE = 0x13
    private const val EXTENDED = 0x21
    private const val MAX_VALUE = 219

    /** The band's own name for how its zones are worked out. */
    private const val METHOD_MAX = 0
    private const val METHOD_RESERVE = 1

    /** The resting rate the vendor's app fills an unused reserve slot with, when none is known. */
    private const val DEFAULT_RESTING = 60

    /** The vendor's defaults: reserve zones as percent of the reserve, threshold zones as percent of the threshold, the threshold at 85 percent of the reserve. */
    private val RESERVE_PERCENT = listOf(59, 74, 84, 88, 95)
    private val THRESHOLD_PERCENT = listOf(67, 80, 89, 97, 102)
    private const val THRESHOLD_OF_RESERVE = 85

    /** The first tag of each posture after the upright one: sitting, swimming, other. */
    private val POSTURES = listOf(0x12, 0x21, 0x30)

    /** A P2P sub-message's kind ([HuaweiP2PSubMessage]): data for the app. */
    private const val SUB_DATA = 2

    /** Whether a band with [capabilities] takes zones over P2P. */
    public fun overTrack(capabilities: HuaweiCapabilities): Boolean = capabilities.expands(TRACK_BIT)

    /** Whether a band with [capabilities] takes zones at all, either way. */
    public fun available(capabilities: HuaweiCapabilities): Boolean =
        overTrack(capabilities) || capabilities.supports(FITNESS, SIMPLE) || capabilities.supports(FITNESS, EXTENDED)

    /** The fitness setting for an older band: its maximum heart rate zones, and the reserve zones where it takes them. */
    public fun setting(zones: HuaweiZones, capabilities: HuaweiCapabilities): HuaweiSetting {
        val extended = capabilities.supports(FITNESS, EXTENDED)
        val slots = Slots(zones)
        return HuaweiSetting(FITNESS, if (extended) EXTENDED else SIMPLE, huaweiTlv {
            child(0x81) {
                byte(0x08, 1)
                byte(0x09, slots.max)
                slots.byMax.forEachIndexed { index, bpm -> byte(0x02 + index, bpm) }
                byte(0x07, slots.max)
                byte(0x0B, slots.max)
                if (extended && zones.restingBpm != null) {
                    slots.byReserve.forEachIndexed { index, bpm -> byte(0x0D + index, bpm) }
                    byte(0x0A, slots.method)
                    byte(0x0C, slots.resting)
                }
            }
        })
    }

    /** The P2P data for a band with the track ability: a sub-message numbered [messageId] carrying the zones. */
    public fun trackMessage(zones: HuaweiZones, messageId: Int): ByteArray {
        return HuaweiP2PSubMessage.encode(SUB_DATA, messageId, trackBody(zones).encode())
    }

    /**
     * The zones as the vendor's app lays them out: the upright ones by the maximum (2 to 6), the
     * maximum (7, 9, 11), the warning above it (8, on), the method (10), the resting rate (12),
     * by the reserve (13 to 17) and by the lactate threshold (63, the threshold, then 64 to 68
     * from zone 5 down); then sitting, swimming and other, fifteen tags each from [POSTURES]:
     * the warning (off), the method, its limit, by the maximum, the maximum, the resting rate and
     * by the reserve.
     */
    internal fun trackBody(zones: HuaweiZones): HuaweiTlv {
        val slots = Slots(zones)
        return huaweiTlv {
            slots.byMax.forEachIndexed { index, bpm -> byte(0x02 + index, bpm) }
            byte(0x07, slots.max)
            byte(0x08, 1)
            byte(0x09, slots.max)
            byte(0x0A, slots.method)
            byte(0x0B, slots.max)
            byte(0x0C, slots.resting)
            slots.byReserve.forEachIndexed { index, bpm -> byte(0x0D + index, bpm) }
            byte(0x3F, slots.threshold)
            slots.byThreshold.asReversed().forEachIndexed { index, bpm -> byte(0x40 + index, bpm) }
            for (first in POSTURES) {
                byte(first, 0)
                byte(first + 1, slots.method)
                byte(first + 2, slots.max)
                slots.byMax.forEachIndexed { index, bpm -> byte(first + 3 + index, bpm) }
                byte(first + 8, slots.max)
                byte(first + 9, slots.resting)
                slots.byReserve.forEachIndexed { index, bpm -> byte(first + 10 + index, bpm) }
            }
        }
    }

    /** What goes in each slot: OpenWatch's zones where a method of its own fills it, the vendor's defaults elsewhere. */
    private class Slots(zones: HuaweiZones) {
        val max = zones.maxBpm.coerceIn(1, MAX_VALUE)
        private val known = zones.restingBpm?.takeIf { it in 1 until max }
        val method = if (known != null) METHOD_RESERVE else METHOD_MAX
        val resting = known ?: DEFAULT_RESTING.coerceAtMost(max - 1)
        val byMax = zones.lowerBpm.map { it.coerceIn(1, MAX_VALUE) }
        val byReserve = if (known != null) byMax else RESERVE_PERCENT.map { (resting + percent(max - resting, it)).coerceAtMost(MAX_VALUE) }
        val threshold = (resting + percent(max - resting, THRESHOLD_OF_RESERVE)).coerceAtMost(MAX_VALUE)
        val byThreshold = THRESHOLD_PERCENT.map { percent(threshold, it).coerceIn(1, MAX_VALUE) }
    }

    /** [percent] of [value], rounded half up, as the vendor's app rounds. */
    private fun percent(value: Int, percent: Int): Int = Math.round(value * percent / 100f)
}
