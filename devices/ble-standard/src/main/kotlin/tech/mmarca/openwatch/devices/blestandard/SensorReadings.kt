package tech.mmarca.openwatch.devices.blestandard

import java.util.UUID
import tech.mmarca.openwatch.devices.core.LiveReading
import tech.mmarca.openwatch.devices.core.LiveReadingKind

/**
 * What one link's values say, as live readings: a strap's heart rate, a power meter's watts, a
 * crank's cadence, a wheel's speed and the distance it turned, a foot pod's speed and cadence.
 * The cadence and the wheel are rates between two counts, so it holds the previous count of each
 * for the life of the link. [bluetoothName] is the pod's, for the one that counts double;
 * [wheelCircumferenceMetres] is read at each wheel count.
 */
internal class SensorReadings(
    private val bluetoothName: String?,
    private val wheelCircumferenceMetres: () -> Double,
) {
    private val speedSensorCrank = CrankCadence()
    private val powerMeterCrank = CrankCadence()
    private val wheel = WheelTravel()

    /** The readings in [bytes], a value of [characteristic] received [atMillis]; none for a value that does not parse. */
    fun of(characteristic: UUID, bytes: ByteArray, atMillis: Long): List<LiveReading> {
        fun reading(kind: LiveReadingKind, value: Double) = LiveReading(kind, atMillis, value)
        return when (characteristic) {
            LiveProfile.HEART_RATE.measurement -> listOfNotNull(
                HeartRateMeasurement.parse(bytes)?.takeIf { it.isUsable }
                    ?.let { reading(LiveReadingKind.HEART_RATE, it.beatsPerMinute.toDouble()) },
            )
            LiveProfile.CYCLING_SPEED_CADENCE.measurement -> {
                val measurement = CyclingSpeedCadenceMeasurement.parse(bytes) ?: return emptyList()
                val step = measurement.wheel?.let { wheel.add(it, wheelCircumferenceMetres()) }
                listOfNotNull(
                    step?.let { reading(LiveReadingKind.CYCLING_SPEED, it.metresPerSecond) },
                    step?.metres?.takeIf { it > 0.0 }?.let { reading(LiveReadingKind.CYCLING_DISTANCE, it) },
                    measurement.crank?.let(speedSensorCrank::add)?.let { reading(LiveReadingKind.CYCLING_CADENCE, it) },
                )
            }
            LiveProfile.CYCLING_POWER.measurement -> {
                val measurement = CyclingPowerMeasurement.parse(bytes) ?: return emptyList()
                listOfNotNull(
                    reading(LiveReadingKind.POWER, measurement.watts.coerceAtLeast(0).toDouble()),
                    measurement.crank?.let(powerMeterCrank::add)?.let { reading(LiveReadingKind.CYCLING_CADENCE, it) },
                )
            }
            LiveProfile.RUNNING_SPEED_CADENCE.measurement -> {
                val measurement = RunningSpeedCadenceMeasurement.parse(bytes) ?: return emptyList()
                listOf(
                    reading(LiveReadingKind.RUNNING_SPEED, measurement.metresPerSecond),
                    reading(LiveReadingKind.CADENCE, measurement.stepsPerMinute(bluetoothName).toDouble()),
                )
            }
            else -> emptyList()
        }
    }
}
