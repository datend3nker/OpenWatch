package tech.mmarca.openwatch.wear.workout

/**
 * Whether a workout fed the phone's positions reads the watch's own GPS. The watch's GPS is on from the start and goes
 * off only once the phone has fed steadily and the watch's receiver is warm (it had a position of its own, so it is
 * back within seconds); it comes on again when the phone goes quiet. A phone that stays in one place while the wearer
 * walks on (left on a bench, within Bluetooth's reach) is not believed again for this workout. Without the phone's
 * first position this changes nothing.
 *
 * App heuristic: no published source for the times, the radius and the step count.
 */
class PhoneGpsSwitch(private val startMillis: Long) {

    /** Whether the watch's own GPS should be read now. */
    var ownGpsOn: Boolean = true
        private set

    /** Whether the watch's receiver is in fact subscribed; the recorder says so. */
    var subscribed = false
    private var askedAt: Long? = null
    private var lostAt = 0L
    private var lastPhone: Long? = null
    private var steadySince = 0L
    private var lastOwn: Long? = null
    private var anchorLatitude = 0.0
    private var anchorLongitude = 0.0
    private var anchorSteps = 0L
    private var anchored = false
    private var distrusted = false

    fun onOwnFix(nowMillis: Long) {
        lastOwn = nowMillis
    }

    /**
     * A usable position of the phone, with the steps the watch has counted in this workout. True when the workout takes
     * it: the watch's own GPS is off or has no position lately, and the phone is believed.
     */
    fun onPhoneFix(nowMillis: Long, latitude: Double, longitude: Double, steps: Long): Boolean {
        if (distrusted) return false
        if (!anchored || metresBetween(anchorLatitude, anchorLongitude, latitude, longitude) > STILL_RADIUS_METRES) {
            anchored = true
            anchorLatitude = latitude
            anchorLongitude = longitude
            anchorSteps = steps
        } else if (steps - anchorSteps >= STILL_STEPS) {
            distrusted = true
            return false
        }
        val last = lastPhone
        if (last == null || nowMillis - last >= SILENCE_MILLIS) steadySince = nowMillis
        // Positions held over a break arrive with old times: steadiness counts from when the watch gave up on the feed.
        steadySince = maxOf(steadySince, lostAt)
        lastPhone = nowMillis
        val own = lastOwn
        return !ownGpsOn || own == null || nowMillis - own >= OWN_RECENT_MILLIS
    }

    /** The state [ownGpsOn] should be in now; true when it changed. */
    fun update(nowMillis: Long): Boolean {
        val last = lastPhone
        val fed = !distrusted && last != null && nowMillis - last < SILENCE_MILLIS
        val on = when {
            !fed -> true
            !ownGpsOn -> false
            else -> !(nowMillis - steadySince >= STEADY_MILLIS && (lastOwn != null || nowMillis - startMillis >= WARM_UP_MILLIS))
        }
        if (on == ownGpsOn) return false
        ownGpsOn = on
        if (on) {
            lostAt = nowMillis
            askedAt = null
        }
        return true
    }

    /** Whether to ask for the watch's GPS (again) now: it should be on and is not, and the last ask is a while ago. */
    fun shouldSubscribe(nowMillis: Long): Boolean {
        if (!ownGpsOn || subscribed) return false
        askedAt?.let { if (nowMillis - it < RETRY_MILLIS) return false }
        askedAt = nowMillis
        return true
    }

    private fun metresBetween(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        WorkoutTracker.distanceBetween(WorkoutFix(0, lat1, lon1), WorkoutFix(0, lat2, lon2))

    companion object {
        /** No usable position from the phone for this long: the watch takes its own GPS back. */
        const val SILENCE_MILLIS = 12_000L

        /** How long the phone has to feed without a break before the watch's GPS goes off. */
        const val STEADY_MILLIS = 15_000L

        /** A watch that found no position by itself in this long gives the phone the route anyway. */
        const val WARM_UP_MILLIS = 90_000L

        const val OWN_RECENT_MILLIS = 5_000L
        const val RETRY_MILLIS = 5_000L
        const val STILL_RADIUS_METRES = 30.0
        const val STILL_STEPS = 150L
    }
}
