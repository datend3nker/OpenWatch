package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import java.time.ZoneOffset
import tech.mmarca.healthcalculations.model.SleepMinuteKind
import tech.mmarca.healthcalculations.model.WearMinuteFlags
import tech.mmarca.healthcalculations.model.WearSleepMinute

/** Builders for worn, well-recorded minutes, so tests only name what they vary. */
object WearSleepMinutes {

    fun minute(
        time: Instant,
        movement: Float,
        heartRate: Float?,
        zone: ZoneOffset,
        kind: SleepMinuteKind = SleepMinuteKind.RAW,
        flags: Int = WearMinuteFlags.HR_RECORDING,
        // A moving wrist spreads the accelerometer and swings its angle, as the trained sleep model reads them.
        sdG: Float = 0.003f + movement * 0.02f,
        zAngleDelta: Float? = if (movement > 0.5f) movement * 2f else 0.3f,
    ): WearSleepMinute = WearSleepMinute(
        time = time,
        zoneOffset = zone,
        kind = kind,
        flags = WearMinuteFlags(flags),
        sampleCount = 300,
        movement = movement,
        heartRate = heartRate,
        heartRateSd = if (heartRate == null) null else 1.5f,
        heartRateSamples = if (heartRate == null) 0 else 6,
        meanG = floatArrayOf(0f, 0f, 1f),
        sdG = floatArrayOf(sdG, sdG, sdG),
        zAngleMin = 88f - (zAngleDelta ?: 0f) / 2f,
        zAngleMax = 90f + (zAngleDelta ?: 0f) / 2f,
        zAngleDelta = zAngleDelta,
    )
}
