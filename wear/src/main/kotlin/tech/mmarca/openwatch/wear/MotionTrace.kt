package tech.mmarca.openwatch.wear

/**
 * The accelerometer's readings through one window, from its sensor thread, judged once at the
 * end ([Stillness]). A spot HRV and a daytime HRV window each keep one.
 */
internal class MotionTrace {
    private val times = ArrayList<Long>()
    private val magnitudes = ArrayList<Double>()

    @Synchronized
    fun add(motion: Motion) {
        if (times.size >= MAX_MOTION_READINGS) return
        times += motion.timeMillis
        magnitudes += motion.magnitude
    }

    @Synchronized
    fun clear() {
        times.clear()
        magnitudes.clear()
    }

    /** Both arrays from one moment, so they are as long as each other. */
    @Synchronized
    fun snapshot(): Pair<LongArray, DoubleArray> = times.toLongArray() to magnitudes.toDoubleArray()

    @Synchronized
    fun moved(): Boolean = Stillness.moved(times.toLongArray(), magnitudes.toDoubleArray())

    private companion object {
        const val MAX_MOTION_READINGS = 2_000
    }
}
