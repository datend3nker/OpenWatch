package tech.mmarca.openwatch.wear

import tech.mmarca.healthcalculations.insights.HeartRateZones
import tech.mmarca.openwatch.wearlink.WearLinkStartProfile

/**
 * The zones of ONE recorded workout whose start carried a [WearLinkStartProfile]: the app's maximum heart rate
 * (on the watch's resting rate) and, when it names all five zones' lower bounds, those bounds. Nothing here reads or
 * writes the watch's settings: without a profile, or for a workout it was not given for, the zones are the watch's own.
 */
object StartProfileZones {
    /** The basis a workout counts its load on: the profile's maximum if it has one, else the watch's own. */
    fun basis(prefs: WatchPreferences, profile: WearLinkStartProfile?): HeartRateZones.Basis? =
        profile?.maxHeartRateBpm?.let { HeartRateZones.Basis(it, prefs.restingHeartRate) } ?: prefs.zoneBasis()

    /** The five zones' lower bounds: the profile's own when it names all five, else those of [basis]; empty without either. */
    fun bounds(prefs: WatchPreferences, profile: WearLinkStartProfile?): List<Int> =
        profile?.zoneBoundsBpm?.takeIf { it.size == HeartRateZones.COUNT } ?: basis(prefs, profile)?.boundsBpm.orEmpty()
}
