package tech.mmarca.openwatch.wearlink

/**
 * One minute of a run's dynamics, worked out on the watch from its motion sensors after the run
 * (health-calculations' `RunningDynamics`), in the link's whole units: tenths of a step per
 * minute, of a percent, of a millisecond, of a degree, and hundredths of a g. [workoutStartMillis]
 * is the start of the run the minute belongs to, which is how the phone joins it to the workout.
 */
data class WearLinkDynamicsMinute(
    val epochMillis: Long,
    val workoutStartMillis: Long,
    val steps: Int,
    val cadence10: Int,
    val stepCv10: Int,
    val contact10: Int?,
    val flight10: Int?,
    val impact100: Int,
    val swing10: Int?,
    val tilt10: Int?,
    val impactAsymmetry10: Int?,
    val contactAsymmetry10: Int?,
)

/**
 * The `RD` line, one a minute, served to `SINCE rd`:
 *
 * `RD <minuteMillis> <workoutStartMillis> <steps> <cadence10> <stepCv10> <contact10|-> <flight10|->
 * <impact100> <swing10|-> <tilt10|-> <impactAsym10|-> <contactAsym10|->`
 *
 * A reader takes the fields it knows and ignores any after them, so the line may grow at its end.
 */
object WearLinkDynamics {

    const val WORD: String = "RD"

    private const val NO_VALUE = "-"
    private const val FIELDS = 13
    private const val MAX_STEPS = 400
    private const val MAX_CADENCE10 = 3_000
    private const val MAX_PERCENT10 = 1_000
    private const val MAX_MILLIS10 = 10_000
    private const val MAX_IMPACT100 = 5_000
    private const val MAX_DEGREES10 = 1_800

    fun format(minute: WearLinkDynamicsMinute): String = with(minute) {
        "$WORD $epochMillis $workoutStartMillis $steps $cadence10 $stepCv10 ${contact10.or()} ${flight10.or()} $impact100 " +
            "${swing10.or()} ${tilt10.or()} ${impactAsymmetry10.or()} ${contactAsymmetry10.or()}"
    }

    /** Null unless [line] is a well-formed `RD` line whose figures a running wrist can have. */
    fun parse(line: String): WearLinkDynamicsMinute? {
        val f = line.trim().split(' ').filter { it.isNotEmpty() }
        if (f.size < FIELDS || f[0] != WORD) return null
        val at = f[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val workout = f[2].toLongOrNull()?.takeIf { it in 1..at } ?: return null
        val optional = listOf(
            6 to (0..MAX_MILLIS10), 7 to (-MAX_MILLIS10..MAX_MILLIS10), 9 to (0..MAX_DEGREES10),
            10 to (-MAX_DEGREES10..MAX_DEGREES10), 11 to (0..MAX_PERCENT10), 12 to (0..MAX_PERCENT10),
        ).associate { (i, range) ->
            if (f[i] == NO_VALUE) i to null else i to (f[i].toIntOrNull()?.takeIf { it in range } ?: return null)
        }
        return WearLinkDynamicsMinute(
            epochMillis = at,
            workoutStartMillis = workout,
            steps = f[3].toIntOrNull()?.takeIf { it in 1..MAX_STEPS } ?: return null,
            cadence10 = f[4].toIntOrNull()?.takeIf { it in 1..MAX_CADENCE10 } ?: return null,
            stepCv10 = f[5].toIntOrNull()?.takeIf { it in 0..MAX_PERCENT10 } ?: return null,
            contact10 = optional[6],
            flight10 = optional[7],
            impact100 = f[8].toIntOrNull()?.takeIf { it in 0..MAX_IMPACT100 } ?: return null,
            swing10 = optional[9],
            tilt10 = optional[10],
            impactAsymmetry10 = optional[11],
            contactAsymmetry10 = optional[12],
        )
    }

    private fun Int?.or(): String = this?.toString() ?: NO_VALUE
}
