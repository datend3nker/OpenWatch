package tech.mmarca.openwatch.data.repository.contract

import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** A watch's pulse-wave windows from [sinceMillis] on, oldest first; the app implements it over its table. */
fun interface PulseWaveWindowSource {
    suspend fun since(deviceId: String, sinceMillis: Long): List<WearLinkPulseWave>
}

/** Whether this is a debuggable build; the app implements it over its build flag. */
fun interface DebugBuild {
    fun isDebug(): Boolean
}
