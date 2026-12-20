package tech.mmarca.openwatch.data.repository.contract

import tech.mmarca.healthcalculations.signal.CuffReading

/**
 * The cuff readings one family of blood pressure monitors holds, for the pairing with the watch's pulse-wave windows
 * (`BpCalibrationPairs`). A family binds its own `@IntoSet`; the pairing reads them all.
 */
fun interface CuffReadingSource {
    /** The readings taken since a monitor was paired, with a time and no flag of a bad measurement, oldest first. */
    suspend fun readings(): List<CuffReading>
}
