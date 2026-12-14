package tech.mmarca.openwatch.wear.vendor.google

import android.content.Context
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.sources.SkinSource
import tech.mmarca.openwatch.wear.sources.VendorSources

/**
 * What a Pixel Watch offers beyond the standard sensors, the package's one
 * entry: its raw skin temperature sensor. Non-wake-up and on-change, it costs little enough to
 * record all day on the wrist ([SkinSource.allDay]). On another vendor's watch the
 * sensor is not there and nothing is offered.
 */
internal object GoogleSources {

    fun build(context: Context, debug: DebugProtocol): VendorSources {
        val skin = SensorSkinTemperatureSource(context, debug)
        return VendorSources(
            // The sensor reports only a change: its silence means the value stands.
            skin = if (skin.isAvailable) SkinSource(skin, SensorSkinTemperatureSource.HOLD_LAST_MILLIS, isWatchSensor = true, allDay = true) else null,
            facts = { listOf("googleSkinSensor" to skin.isAvailable) },
        )
    }
}
