package tech.mmarca.openwatch.devices.wearos

import java.time.Duration
import java.time.Instant
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason
import tech.mmarca.healthcalculations.model.WearSleepMinute

/**
 * Whether a nap candidate is so clear that asking is pointless, and only then. Every one of these holds: at least
 * [MIN_DURATION] long, the pulse under the waking level for [MIN_DEEP_SHARE] of it, the model's sleep vote for
 * [MIN_SLEEP_VOTE_SHARE] of it, the upper quartile of the wake probability at most [MAX_WAKE_P75], no minute with
 * the screen on, no step, and no workout over it. One doubt and the wearer is asked. Pure; the phone's switch for it
 * is the caller's.
 */
internal object WearOsNapAutoConfirm {
    val MIN_DURATION: Duration = Duration.ofMinutes(45)
    const val MIN_DEEP_SHARE = 0.95f
    const val MIN_SLEEP_VOTE_SHARE = 0.95f
    const val MAX_WAKE_P75 = 0.35f

    fun isUnambiguous(
        reason: NapReason,
        minutes: List<WearSleepMinute>,
        steps: List<WearOsStepMinute>,
        workouts: List<ClosedRange<Instant>>,
    ): Boolean {
        val from = reason.nap.onset
        val to = reason.nap.end
        if (Duration.between(from, to) < MIN_DURATION) return false
        if (reason.deepShare < MIN_DEEP_SHARE || reason.sleepVoteShare < MIN_SLEEP_VOTE_SHARE) return false
        val p75 = reason.wakeProbability.lastOrNull() ?: return false
        if (reason.wakeProbability.size != QUARTILES || p75 > MAX_WAKE_P75) return false
        if (minutes.any { !it.time.isBefore(from) && it.time.isBefore(to) && it.flags.isScreenOn }) return false
        // A step minute starts inside the nap, or began a minute before its onset and ran into it.
        if (steps.any { it.steps > 0 && it.start.plusSeconds(MINUTE) > from && it.start < to }) return false
        return workouts.none { it.start < to && it.endInclusive > from }
    }

    private const val QUARTILES = 3
    private const val MINUTE = 60L
}
