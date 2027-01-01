package tech.mmarca.openwatch.wear.workout

import android.os.BatteryManager
import kotlinx.coroutines.flow.update
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics

/** A line on the screen while the charge is at 15 percent or less, and one buzz for it; the workout goes on. */
internal fun WorkoutRecorder.warnLowBattery(mayBuzz: Boolean) {
    val battery = context.getSystemService(BatteryManager::class.java) ?: return
    val percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    // Reads the charge, never `isCharging` alone: a property that is not there reads as Int.MIN_VALUE.
    val charging = battery.isCharging
    state.update { it.copy(lowBattery = percent in 0..LowBatteryWarning.THRESHOLD_PERCENT && !charging) }
    if (mayBuzz && lowBattery.check(if (percent in 0..100) percent else -1, charging)) {
        debug.event("Workout", "low_battery")
        Haptics.play(context, HapticCue.LOW_BATTERY)
    }
}
