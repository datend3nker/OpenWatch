package tech.mmarca.openwatch.wear.workout

import kotlin.math.pow
import kotlin.math.roundToInt
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * The GPS saving mode of a workout with a route sport: a longer interval between the GPS requests,
 * and no route kept or sent. Distance, average speed and the highest speed are worked out from the
 * fixes that arrive; the height climbed and descended comes from the barometer, which does not
 * need the GPS.
 *
 * What it really gives. [INTERVAL_MILLIS] is passed to Android's `LocationManager` as the minimum
 * time between updates. The platform hands that to the GNSS driver, which may let the receiver
 * sleep between fixes if its hardware and firmware can; it need not, and then only the number of
 * fixes the app processes falls. No saving in battery percent was measured for this mode, so none
 * is claimed: the guaranteed part is fewer wake-ups of the app, less data kept and no route. What
 * the mode costs is certain: with a fix every ten seconds a distance cuts every curve short and
 * is a lower bound; the highest speed is the highest the fixes reported (the receiver's own
 * Doppler speed where it gives one), so a peak between two fixes is missed and it too is a lower
 * bound; nothing is smoothed or filled in. A pause by itself (see [AutoPause]) needs a fix every
 * few seconds, so it is off in this mode.
 *
 * Speed has no source but the GPS: the barometer gives vertical movement only, which is why
 * [DescentMeter] counts the metres descended and no speed. Counting runs and the highest
 * vertical speed are not done.
 *
 * App heuristic: no published source for [INTERVAL_MILLIS] and [SPEED_STALE_MILLIS]. Context only: a smartphone's 1 Hz
 * GNSS position error is about 4 to 6 m (Petrella et al., PLoS One 2025;20:e0327896, doi:10.1371/journal.pone.0327896).
 */
object GpsSaver {
    /** The wearer's three stages for a workout with a route, on the start screen. */
    enum class Mode {
        /** A fix every second and the route kept. */
        ON,

        /** The saving mode: a fix every ten seconds, no route kept. */
        SAVER,

        /** No location at all: no speed, distance or route; height, descent, heart rate and time stay. */
        OFF,
        ;

        /** The next stage a tap on the start screen's button goes to. */
        fun next(): Mode = entries[(ordinal + 1) % entries.size]

        /** Whether the workout asks for location at all. */
        val usesGps: Boolean get() = this != OFF

        /** The saving mode's choice to hand the recorder; null where there is no location. */
        val saver: Boolean? get() = (this == SAVER).takeIf { usesGps }
    }

    /** The stage the start screen begins at: the saving mode where [applies], else on. A sport without a route has none. */
    fun modeFor(sport: WorkoutSport, setting: Boolean): Mode? =
        if (!sport.gps) null else if (applies(sport, setting)) Mode.SAVER else Mode.ON

    /**
     * The minimum time between two GPS updates asked for in the saving mode. More than ten seconds:
     * Android's GNSS provider lets a receiver without its own scheduling rest only above that.
     */
    const val INTERVAL_MILLIS: Long = 11_000L

    /** The interval of the normal mode: one fix a second. */
    const val NORMAL_INTERVAL_MILLIS: Long = 1_000L

    /** A speed is current for this long after its fix in the saving mode: two fixes and a margin. */
    const val SPEED_STALE_MILLIS: Long = 25_000L

    /** Whether [sport] records in the saving mode when the wearer's setting is [setting]; a sport without a route never does. */
    fun applies(sport: WorkoutSport, setting: Boolean): Boolean = sport.gps && (sport.savesGps || setting)

    /** What the start screen's switch shows first: the saving mode [sport] records in unless the wearer says otherwise. */
    fun defaultFor(sport: WorkoutSport, setting: Boolean): Boolean = applies(sport, setting)

    /**
     * Whether a workout of [sport] started with the wearer's [choice] records in the saving mode: the choice where one
     * was made on the start screen, else [applies] with the [setting] (a start from the phone or a credited one).
     */
    fun chosen(sport: WorkoutSport, setting: Boolean, choice: Boolean?): Boolean = sport.gps && (choice ?: applies(sport, setting))

    /** The interval between GPS updates to ask for. */
    fun intervalMillis(saver: Boolean): Long = if (saver) INTERVAL_MILLIS else NORMAL_INTERVAL_MILLIS

    /** Whether a route is kept (stored, and sent to the phone): never in the saving mode. */
    fun keepsRoute(saver: Boolean): Boolean = !saver
}

/**
 * Metres descended, from barometer readings: the mirror of [tech.mmarca.openwatch.wear.AscentMinuteCounter].
 * Readings are averaged over [SMOOTHING_MILLIS] and turned into altitude; a fall counts once it
 * reaches [DEAD_BAND_METRES] below the highest altitude since the last counted fall, with all of its
 * metres, and a rise moves that high point up. The dead band keeps the barometer's wobble from
 * adding up. A gap without readings of more than [MAX_GAP_MILLIS] drops the high point, since the
 * weather moves the pressure meanwhile. Pure.
 */
class DescentMeter {
    private var bucketStart = NO_BUCKET
    private var bucketSum = 0.0
    private var bucketCount = 0
    private var highest: Double? = null
    private var descent = 0.0

    /** Metres descended so far, with the fall of the reading bucket still open, which is not applied to the meter itself. */
    val metres: Int get() = (descent + pendingFall()).roundToInt()

    private fun pendingFall(): Double {
        val high = highest
        if (bucketCount == 0) return 0.0
        val fall = (high ?: return 0.0) - altitudeOf(bucketSum / bucketCount)
        return if (fall >= DEAD_BAND_METRES) fall else 0.0
    }

    /** Forgets the altitude the descent is measured from, and the open bucket, keeping the metres counted: after a pause, whatever moved meanwhile adds nothing. */
    fun rebase() {
        descent += pendingFall()
        highest = null
        bucketStart = NO_BUCKET
        bucketSum = 0.0
        bucketCount = 0
    }

    /** Whether a reading was taken at all. */
    var hasReadings: Boolean = false
        private set

    fun onPressure(epochMillis: Long, hectopascals: Float) {
        if (!hectopascals.isFinite() || hectopascals <= 0f) return
        hasReadings = true
        val bucket = epochMillis - Math.floorMod(epochMillis, SMOOTHING_MILLIS)
        if (bucket != bucketStart) {
            if (bucketCount > 0) onAltitude(altitudeOf(bucketSum / bucketCount))
            if (bucketStart != NO_BUCKET && bucket - bucketStart > MAX_GAP_MILLIS) highest = null
            bucketStart = bucket
            bucketSum = 0.0
            bucketCount = 0
        }
        bucketSum += hectopascals
        bucketCount++
    }

    private fun onAltitude(metres: Double) {
        val high = highest
        if (high == null || metres >= high) {
            highest = metres
            return
        }
        if (high - metres < DEAD_BAND_METRES) return
        descent += high - metres
        highest = metres
    }

    private fun altitudeOf(hectopascals: Double): Double = 44_330.0 * (1.0 - (hectopascals / 1013.25).pow(1.0 / 5.255))

    companion object {
        const val DEAD_BAND_METRES = 3.0
        const val SMOOTHING_MILLIS = 10_000L
        const val MAX_GAP_MILLIS = 2 * 60_000L
        private const val NO_BUCKET = Long.MIN_VALUE
    }
}

/**
 * A running workout's one warning that the battery is low: true once, the first time the charge reads
 * [THRESHOLD_PERCENT] or less while not charging. A charge back above [RESET_PERCENT] arms it again. Pure.
 */
class LowBatteryWarning {
    private var warned = false

    fun check(percent: Int, charging: Boolean): Boolean {
        if (percent < 0) return false
        if (percent > RESET_PERCENT) warned = false
        if (warned || charging || percent > THRESHOLD_PERCENT) return false
        warned = true
        return true
    }

    companion object {
        const val THRESHOLD_PERCENT = 15
        const val RESET_PERCENT = 25
    }
}
