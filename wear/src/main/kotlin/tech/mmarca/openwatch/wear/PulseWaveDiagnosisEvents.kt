package tech.mmarca.openwatch.wear

import tech.mmarca.healthcalculations.signal.PulseWaveDiagnosis

/**
 * The debug event for a pulse-wave window that gave no row: the gate that dropped it and the counts at each gate
 * ([PulseWaveDiagnosis]). Counts and names only, never a sample.
 */
internal fun DebugProtocol.pulseWaveRejected(tag: String, d: PulseWaveDiagnosis) {
    if (!isEnabled) return
    event(
        tag, "window_rejected",
        "why" to d.rejection?.name,
        "samples" to d.samples,
        "spanMs" to d.spanMillis.toLong(),
        "longestGapMs" to d.longestGapMillis.toLong(),
        "detected" to d.detectedBeats,
        "measured" to d.measuredBeats,
        "usable" to d.usableBeats,
        "quality" to d.signalQuality,
        "medianIntervalMs" to d.medianIntervalMillis?.toLong(),
        "upsideDown" to d.upsideDown,
        "beatRejections" to d.beatRejections.entries.joinToString(",") { "${it.key.name}=${it.value}" },
    )
}
