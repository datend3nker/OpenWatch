package tech.mmarca.openwatch.wear

import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.signal.PulseWaveWindow
import tech.mmarca.openwatch.wearlink.WearLinkPulseWave

/** What a [PulseWaveWindow] becomes on the link's whole units ([WearLinkPulseWave]). Pure. */
object PulseWaveRow {

    private const val MAX_MILLIS10 = 20_000
    private const val MAX_RATIO1000 = 20_000

    /** The row for the window that started at [startMillis]; [motionLevel] (m/s²) is the window's own, from [PulseWaveSchedule.motionLevel]. */
    fun of(startMillis: Long, window: PulseWaveWindow, motionLevel: Double?, onDemand: Boolean = false): WearLinkPulseWave = WearLinkPulseWave(
        epochMillis = startMillis,
        beats = window.usableBeats.coerceIn(1, 200),
        detectedBeats = window.detectedBeats.coerceIn(window.usableBeats.coerceIn(1, 200), 201),
        quality100 = (window.signalQuality * 100).roundToInt().coerceIn(0, 100),
        intervalMillis = window.intervalMillis.roundToInt().coerceIn(1, 2_000),
        rise10 = (window.riseMillis * 10).roundToInt().coerceIn(1, MAX_MILLIS10),
        widthHalf10 = window.widthHalfMillis?.let { (it * 10).roundToInt().coerceIn(1, MAX_MILLIS10) },
        bOverA1000 = window.bOverA?.let { (it * 1000).roundToInt().coerceIn(-MAX_RATIO1000, 0) },
        augmentation1000 = window.augmentationProxy?.let { (it * 1000).roundToInt().coerceIn(-MAX_RATIO1000, MAX_RATIO1000) },
        motion1000 = (motionLevel ?: window.motionLevel)?.let { (it * 1000).roundToInt().coerceAtLeast(0) },
        onDemand = onDemand,
    )
}
