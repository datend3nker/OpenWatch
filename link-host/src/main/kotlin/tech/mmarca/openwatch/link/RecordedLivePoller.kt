package tech.mmarca.openwatch.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openwatch.devices.core.RecordedWorkoutLive
import tech.mmarca.openwatch.devices.core.RecordedWorkoutLiveAnswer
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase
import tech.mmarca.openwatch.devices.core.RecordedWorkoutState

/**
 * Asks a device for the live figures of the workout it records for one app, and hands them to the
 * OpenLink host ([publish]). Kept cheap on purpose, since each ask wakes the link:
 *
 * - [ACTIVE_MILLIS] while the workout runs, [PAUSED_MILLIS] while it is paused (nothing moves), and
 *   [BACKOFF_MILLIS] when the watch could not be reached;
 * - nothing is asked while no client listens ([hasListener]); the poller looks again each [IDLE_MILLIS];
 * - nothing is asked while a control command of the app is pending ([controlPending]), and a command
 *   that just ended wakes the poller at once ([nudge]), so a lap shows its step without the wait;
 * - it ends with the workout ([isCurrent] false, a phase that is over, or the watch answering that it is).
 *
 * The figures are held in memory for the one publish; nothing here logs a value.
 */
internal class RecordedLivePoller(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val hasListener: () -> Boolean,
    private val phase: () -> RecordedWorkoutPhase?,
    private val controlPending: () -> Boolean,
    /** Bumped when a control command of the app is answered: an ask begun before it is older than the command. */
    private val generation: () -> Int,
    private val isCurrent: () -> Boolean,
    private val ask: suspend () -> RecordedWorkoutLiveAnswer?,
    private val publish: (OpenLinkLiveMetrics) -> Unit,
    /** The watch said the workout is no longer running: what it said, to be reported like any answer. */
    private val over: suspend (RecordedWorkoutState) -> Unit,
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch { run() }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }

    /** Asks again without waiting out the interval. */
    fun nudge() {
        wake.trySend(Unit)
    }

    private suspend fun run() {
        var wait = ACTIVE_MILLIS
        while (isCurrent()) {
            // An interval is cut short by a nudge, never by a pause: a pause just changes the next interval.
            withTimeoutOrNull(wait) { wake.receive() }
            if (!isCurrent()) return
            val current = phase()
            if (current != RecordedWorkoutPhase.RECORDING && current != RecordedWorkoutPhase.PAUSED) {
                // Not known yet, or over: the state poll owns those; look again soon, end when it ends the workout.
                wait = ACTIVE_MILLIS
                continue
            }
            wait = when {
                controlPending() -> CONTROL_RETRY_MILLIS
                !hasListener() -> IDLE_MILLIS
                else -> askOnce(current)
            }
        }
    }

    /** One ask; the interval before the next. */
    private suspend fun askOnce(current: RecordedWorkoutPhase): Long {
        val askedGeneration = generation()
        val answer = ask() ?: return BACKOFF_MILLIS
        // A command arrived while this one was on the link, or was answered in the gap before this one returned: its answer is older than the command.
        if (controlPending() || generation() != askedGeneration || !isCurrent()) return CONTROL_RETRY_MILLIS
        when (answer) {
            is RecordedWorkoutLiveAnswer.Figures -> publish(answer.live.toLink(clock()))
            is RecordedWorkoutLiveAnswer.Over -> {
                over(answer.state)
                return ACTIVE_MILLIS
            }
        }
        return if (current == RecordedWorkoutPhase.PAUSED) PAUSED_MILLIS else ACTIVE_MILLIS
    }

    private fun RecordedWorkoutLive.toLink(atMillis: Long) = OpenLinkLiveMetrics(
        elapsedSeconds = elapsedSeconds,
        heartRateBpm = heartRateBpm,
        zone = zone,
        distanceMeters = distanceMeters,
        speedDmPerSecond = speedDmPerSecond,
        altitudeMeters = altitudeMeters,
        stepIndex = stepIndex,
        stepRemainingSeconds = stepRemainingSeconds,
        lapCount = lapCount,
        shadowLeadSeconds = shadow?.leadSeconds,
        shadowLeadMeters = shadow?.leadMeters,
        shadowPaceDeltaSecPerKm = shadow?.paceDeltaSecPerKm,
        shadowHeartRateDeltaBpm = shadow?.heartRateDeltaBpm,
        shadowPowerDeltaWatts = shadow?.powerDeltaWatts,
        atMillis = atMillis,
    )

    internal companion object {
        const val ACTIVE_MILLIS = 5_000L
        const val PAUSED_MILLIS = 15_000L
        const val BACKOFF_MILLIS = 30_000L
        const val IDLE_MILLIS = 15_000L
        const val CONTROL_RETRY_MILLIS = 1_000L
    }
}
