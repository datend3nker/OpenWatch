package tech.mmarca.openwatch.wear

/**
 * The "measure now" pulse-wave window, for the comparison with a cuff reading: 60 seconds of raw PPG on an
 * arm that rests, under the rules of the daytime log ([PulseWaveSchedule.atRest], [Stillness]) but
 * started by the wearer, at any hour and outside the log's daily count. Pure.
 */
object OnDemandPulseWave {

    const val WINDOW_MILLIS = 60_000L

    /** How long the wearer is given to bring the arm to rest before the window starts. */
    const val REST_WAIT_MILLIS = 20_000L

    /** Readings in a block before its spread is trusted, as in [Stillness]. */
    private const val MIN_READINGS = 10

    /**
     * Whether the arm moves now, judged from the last [Stillness.BLOCK_MILLIS] of the readings ([timesMillis]
     * ascending, [magnitudes] at them): the window is ended at once, rather than after its last second. False
     * while there is too little to judge; [Stillness.moved] still judges the whole window at its end.
     */
    fun movingNow(timesMillis: LongArray, magnitudes: DoubleArray): Boolean {
        if (timesMillis.isEmpty() || timesMillis.size != magnitudes.size) return false
        val from = timesMillis.indexOfFirst { it >= timesMillis.last() - Stillness.BLOCK_MILLIS }
        val recent = magnitudes.drop(from)
        if (recent.size < MIN_READINGS) return false
        return Stillness.spread(recent) > Stillness.MAX_SPREAD
    }
}
