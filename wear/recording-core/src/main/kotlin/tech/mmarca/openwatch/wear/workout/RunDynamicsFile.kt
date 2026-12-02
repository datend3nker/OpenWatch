package tech.mmarca.openwatch.wear.workout

import kotlin.math.roundToInt
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.healthcalculations.insights.MotionSeries
import tech.mmarca.healthcalculations.insights.RunningDynamics
import tech.mmarca.openwatch.wearlink.WearLinkDynamicsMinute

/**
 * A run's dynamics from the motion file `MotionLog` wrote (`epochMillis,sensor,x,y,z`, `a` for the
 * accelerometer, `g` for the gyroscope), read a window at a time: a run of hours is hundreds of
 * thousands of readings, which a watch should not hold at once. Each window of [WINDOW_MILLIS] is
 * read with [MARGIN_MILLIS] on both sides, so the filters have settled where its minutes are kept;
 * a minute belongs to the window it starts in, on the grid of the run's start.
 */
object RunDynamicsFile {

    const val WINDOW_MILLIS: Long = 10 * 60_000L
    const val MARGIN_MILLIS: Long = 15_000L

    /** The run's minutes in the link's units, oldest first; empty for a file with no running in it. */
    fun analyze(lines: Sequence<String>, startMillis: Long, pauses: List<LongRange>): List<WearLinkDynamicsMinute> {
        val accel = Buffer()
        val gyro = Buffer()
        val minutes = mutableListOf<WearLinkDynamicsMinute>()
        var windowStart = startMillis

        fun flush(until: Long) {
            while (windowStart + WINDOW_MILLIS + MARGIN_MILLIS <= until) {
                minutes += window(accel, gyro, windowStart, startMillis, pauses)
                windowStart += WINDOW_MILLIS
                accel.dropBefore(windowStart - MARGIN_MILLIS)
                gyro.dropBefore(windowStart - MARGIN_MILLIS)
            }
        }

        for (line in lines) {
            val f = line.split(',')
            if (f.size < FIELDS) continue
            val at = f[0].toLongOrNull() ?: continue
            val x = f[2].toFloatOrNull() ?: continue
            val y = f[3].toFloatOrNull() ?: continue
            val z = f[4].toFloatOrNull() ?: continue
            when (f[1]) {
                "a" -> accel.add(at, x, y, z)
                "g" -> gyro.add(at, x, y, z)
                else -> continue
            }
            flush(at)
        }
        if (accel.size > 0) minutes += window(accel, gyro, windowStart, startMillis, pauses)
        return minutes
    }

    private fun window(
        accel: Buffer,
        gyro: Buffer,
        from: Long,
        workoutStart: Long,
        pauses: List<LongRange>,
    ): List<WearLinkDynamicsMinute> =
        RunningDynamics.analyze(accel.series(), gyro.series(), workoutStart, pauses)
            .filter { it.minuteStart.toEpochMilli() in from until from + WINDOW_MILLIS }
            .map { it.toLink(workoutStart) }

    private fun DynamicsMinute.toLink(workoutStart: Long) = WearLinkDynamicsMinute(
        epochMillis = minuteStart.toEpochMilli(),
        workoutStartMillis = workoutStart,
        steps = steps,
        cadence10 = (cadenceSpm * 10).roundToInt(),
        stepCv10 = (stepTimeCvPercent * 10).roundToInt(),
        contact10 = contactMs?.let { (it * 10).roundToInt() },
        flight10 = flightMs?.let { (it * 10).roundToInt() },
        impact100 = (impactG * 100).roundToInt(),
        swing10 = swingDeg?.let { (it * 10).roundToInt() },
        tilt10 = forearmTiltDeg?.let { (it * 10).roundToInt() },
        impactAsymmetry10 = impactAsymmetryPercent?.let { (it * 10).roundToInt() },
        contactAsymmetry10 = contactAsymmetryPercent?.let { (it * 10).roundToInt() },
    )

    /** One sensor's readings in growing arrays, so a window is a copy and the rest is dropped in place. */
    private class Buffer {
        private var millis = LongArray(INITIAL)
        private var x = FloatArray(INITIAL)
        private var y = FloatArray(INITIAL)
        private var z = FloatArray(INITIAL)
        var size = 0
            private set

        fun add(at: Long, vx: Float, vy: Float, vz: Float) {
            if (size == millis.size) {
                millis = millis.copyOf(size * 2)
                x = x.copyOf(size * 2)
                y = y.copyOf(size * 2)
                z = z.copyOf(size * 2)
            }
            millis[size] = at
            x[size] = vx
            y[size] = vy
            z[size] = vz
            size++
        }

        fun dropBefore(at: Long) {
            var first = 0
            while (first < size && millis[first] < at) first++
            if (first == 0) return
            millis.copyInto(millis, 0, first, size)
            x.copyInto(x, 0, first, size)
            y.copyInto(y, 0, first, size)
            z.copyInto(z, 0, first, size)
            size -= first
        }

        fun series() = MotionSeries(millis.copyOf(size), x.copyOf(size), y.copyOf(size), z.copyOf(size))
    }

    private const val FIELDS = 5
    private const val INITIAL = 64 * 1024
}
