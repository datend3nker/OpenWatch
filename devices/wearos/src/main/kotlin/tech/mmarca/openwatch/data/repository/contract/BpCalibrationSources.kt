package tech.mmarca.openwatch.data.repository.contract

import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** The cuff readings the phone holds, from every blood pressure monitor it pairs; the app implements it over the monitors' stores. */
fun interface CuffReadingSource {
    /** The readings taken since a monitor was paired, with a time and no flag of a bad measurement, oldest first. */
    suspend fun readings(): List<CuffReading>
}

/** A watch's pulse-wave windows from [sinceMillis] on, oldest first; the app implements it over its table. */
fun interface PulseWaveWindowSource {
    suspend fun since(deviceId: String, sinceMillis: Long): List<WearLinkPulseWave>
}

/** Whether this is a debuggable build; the app implements it over its build flag. */
fun interface DebugBuild {
    fun isDebug(): Boolean
}
