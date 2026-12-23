package tech.mmarca.openwatch.devices.blestandard

/**
 * Turns a sensor's revolution counts into a rate, one measurement at a time: the revolutions since
 * the previous count over the time between their last events. The event clock wraps every 64
 * seconds; a count that went back (the sensor reset) starts again from it.
 */
private class RevolutionRate {
    private var previousCount: Long? = null
    private var previousTime: Int = 0

    /**
     * Revolutions a second since the previous count, and how many there were; zero revolutions
     * a second when no new revolution ended (the wheel or crank stands still), null for the first
     * count and one that went back.
     */
    fun add(count: Long, eventTime1024: Int): Pair<Double, Long>? {
        val previous = previousCount
        val elapsed = (eventTime1024 - previousTime + EVENT_CLOCK_WRAP) % EVENT_CLOCK_WRAP
        previousCount = count
        previousTime = eventTime1024
        if (previous == null || count < previous) return null
        val revolutions = count - previous
        if (elapsed == 0) return 0.0 to 0L
        return revolutions * EVENT_UNITS_PER_SECOND / elapsed to revolutions
    }

    private companion object {
        const val EVENT_CLOCK_WRAP = 0x10000
        const val EVENT_UNITS_PER_SECOND = 1024.0
    }
}

/** A crank's cadence, revolutions a minute, from its counts. */
public class CrankCadence {
    private val rate = RevolutionRate()

    /** The cadence since the previous count; null for the first one, and after a reset. */
    public fun add(crank: CrankRevolutions): Double? = rate.add(crank.count, crank.eventTime1024)?.let { (perSecond, _) -> perSecond * 60.0 }
}

/** A wheel's speed and the distance it turned, from its counts and its circumference. */
public class WheelTravel {
    private val rate = RevolutionRate()

    /** A speed in metres a second and the metres the wheel turned since the previous count. */
    public data class Step(public val metresPerSecond: Double, public val metres: Double)

    /**
     * The step since the previous count, on a wheel [circumferenceMetres] round; null for the
     * first count and after a reset. A step faster than any bike goes is a corrupt count: its
     * speed stands, its distance is none.
     */
    public fun add(wheel: WheelRevolutions, circumferenceMetres: Double): Step? {
        val (perSecond, revolutions) = rate.add(wheel.count, wheel.eventTime1024) ?: return null
        val speed = perSecond * circumferenceMetres
        val metres = if (speed <= MAX_PLAUSIBLE_METRES_PER_SECOND) revolutions * circumferenceMetres else 0.0
        return Step(speed, metres)
    }

    private companion object {
        const val MAX_PLAUSIBLE_METRES_PER_SECOND = 40.0
    }
}
