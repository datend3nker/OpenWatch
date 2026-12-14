package tech.mmarca.openwatch.devices.garmin

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Each watch's [GarminSyncTrace], by its address: one trace that its syncs and its held link
 * both write, so the lines read in the order things happened. In memory only, gone with the
 * process; the device screen shows it on a tap and it leaves the phone only by the wearer's
 * own Copy or Share.
 */
@Singleton
class GarminSyncTraces @Inject constructor() {
    private val traces = ConcurrentHashMap<String, GarminSyncTrace>()

    fun of(address: String): GarminSyncTrace =
        traces.getOrPut(address.uppercase(Locale.ROOT)) { GarminSyncTrace() }
}
