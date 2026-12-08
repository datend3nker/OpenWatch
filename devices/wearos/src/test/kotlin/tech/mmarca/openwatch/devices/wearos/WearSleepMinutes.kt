package tech.mmarca.openwatch.devices.wearos

import java.time.Instant
import java.time.ZoneOffset
import tech.mmarca.healthcalculations.model.SleepMinuteKind
import tech.mmarca.healthcalculations.model.WearMinuteFlags
import tech.mmarca.healthcalculations.model.WearSleepMinute

/**
 * Builders for worn, well-recorded minutes, so tests only name what they vary. A moving minute's
 * accelerometer spread and arm angle follow its movement, as on a Galaxy Watch7 (a movement of 3
 * to 8 spreads about 0.3 g per axis and turns the arm about 9°); a still one barely moves.
 */
object WearSleepMinutes {

    fun minute(
        time: Instant,
        movement: Float,
        heartRate: Float?,
        zone: ZoneOffset,
        kind: SleepMinuteKind = SleepMinuteKind.RAW,
        flags: Int = WearMinuteFlags.HR_RECORDING,
        sdG: Float = if (movement >= 0.5f) 0.1f + 0.03f * movement else 0.003f,
        zAngleDelta: Float? = if (movement >= 0.5f) 1.5f * movement else 0.3f,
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
        zAngleMin = 88f,
        zAngleMax = 90f,
        zAngleDelta = zAngleDelta,
    )
}
