package tech.mmarca.openwatch.data.repository.contract

import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/**
 * Where the Wear OS sync keeps the watch's pulse-wave windows, which no Health Connect type holds: the
 * app's table in `:core:data`. A window stored again replaces itself.
 */
fun interface WearOsPulseWaveRepository {
    suspend fun store(deviceId: String, windows: List<WearLinkPulseWave>)
}
