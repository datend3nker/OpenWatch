package tech.mmarca.openwatch.devices.huawei

/** One heart rate the band measured, at [epochSecond]. */
public class HuaweiHeartRateReading(public val epochSecond: Long, public val bpm: Int)

/**
 * The band's heart rate as it measures it, as Huawei Health asks for it during a workout it
 * runs (a capture of 2026-12-20): switched on with [switch], after which the band sends a
 * reading every five seconds unasked ([READINGS], read by [readings]) until switched off. The
 * same service carries the one-minute rhythm test the stress calibration runs ([HuaweiStress]),
 * with other codes.
 */
public object HuaweiLiveHeartRate {
    public const val SERVICE: Int = 0x19
    public const val SWITCH: Int = 0x01
    public const val READINGS: Int = 0x03

    private const val ON = 1
    private const val OFF = 2

    /** The band's code for no reading. */
    private const val NONE = 0xFF

    /** Whether a band with [capabilities] streams its heart rate. */
    public fun available(capabilities: HuaweiCapabilities): Boolean =
        capabilities.supports(SERVICE, SWITCH) && capabilities.supports(SERVICE, READINGS)

    /** The stream on, or off. */
    public fun switch(on: Boolean): HuaweiTlv = huaweiTlv { byte(0x01, if (on) ON else OFF) }

    /** The readings one message carries; one with no heart rate (0 or the band's 255) is left out. */
    public fun readings(body: HuaweiTlv): List<HuaweiHeartRateReading> =
        body.child(0x81)?.children(0x82).orEmpty().mapNotNull { reading ->
            val bpm = reading.byte(0x03)?.takeIf { it in 1 until NONE } ?: return@mapNotNull null
            val at = reading.int(0x04)?.toLong()?.and(0xFFFF_FFFFL) ?: return@mapNotNull null
            HuaweiHeartRateReading(at, bpm)
        }
}
