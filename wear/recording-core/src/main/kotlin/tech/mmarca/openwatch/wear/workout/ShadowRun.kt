package tech.mmarca.openwatch.wear.workout

import kotlin.math.abs
import tech.mmarca.healthcalculations.insights.LiveRunningPower
import tech.mmarca.healthcalculations.insights.ShadowReference
import tech.mmarca.healthcalculations.insights.ShadowRouteMatcher
import tech.mmarca.healthcalculations.insights.ShadowStatus
import tech.mmarca.healthcalculations.insights.shadowStatus

/**
 * One workout against its shadow: the fixes place it on the earlier route, and each tick says where it stands. The race
 * starts at the first fix, so the seconds the GPS took to find the watch are not lost ground. At the end of the reference
 * distance the figures stay as the result. With [runningWeightKg] the power is estimated as the reference's was.
 */
class ShadowRun(val reference: ShadowReference, runningWeightKg: Double?) {
    enum class Cue { LOST_LEAD, TOOK_LEAD }

    data class Update(val status: ShadowStatus, val cue: Cue? = null)

    private val matcher = ShadowRouteMatcher(reference)
    private val power = runningWeightKg?.let(::LiveRunningPower)
    private var progress = 0.0
    private var startSeconds: Long? = null
    private var ahead: Boolean? = null
    private var result: ShadowStatus? = null

    fun onFix(latitude: Double, longitude: Double, snapshot: WorkoutSnapshot) {
        if (startSeconds == null) startSeconds = snapshot.activeSeconds
        progress = matcher.onFix(latitude, longitude, snapshot.distanceMetres?.toDouble() ?: 0.0)
    }

    /** Null until the first fix. */
    fun update(snapshot: WorkoutSnapshot): Update? {
        result?.let { return Update(it) }
        val start = startSeconds ?: return null
        val speed = snapshot.speedMetresPerSecond.takeUnless { snapshot.paused }
        val watts = speed?.let { power?.at(progress, snapshot.altitudeMetres?.toDouble(), it) }
        val status = shadowStatus(reference, progress, snapshot.activeSeconds - start, speed, snapshot.heartRateBpm, watts)
        if (status.finished) result = status
        var cue: Cue? = null
        if (abs(status.leadSeconds) >= LEAD_MARGIN_SECONDS) {
            val now = status.leadSeconds > 0
            if (ahead != null && ahead != now) cue = if (now) Cue.TOOK_LEAD else Cue.LOST_LEAD
            ahead = now
        }
        return Update(status, cue)
    }

    private companion object {
        /** App heuristic: a lead or a gap smaller than this is level, so a runner beside the shadow is not buzzed. */
        const val LEAD_MARGIN_SECONDS = 3
    }
}
