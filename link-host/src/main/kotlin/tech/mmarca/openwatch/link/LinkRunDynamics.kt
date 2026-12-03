package tech.mmarca.openwatch.link

import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import tech.mmarca.openlink.OpenLinkDataWritten
import tech.mmarca.openlink.OpenLinkRunDynamics
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.data.local.wearos.RunDynamicsDao
import tech.mmarca.openwatch.data.local.wearos.RunDynamicsMinuteEntity

/**
 * The runs' dynamics the watches sent of the last [WINDOW] (from the app's start), as OpenLink
 * hands them on: kept as a StateFlow, so the binder thread reads them from memory. The window
 * is fixed at the app's start; a run older than it in a long-lived process is still answered.
 */
@Singleton
class LinkRunDynamics @Inject constructor(
    dao: RunDynamicsDao,
    @ApplicationScope appScope: CoroutineScope,
) {
    /** Null until the table's first read, so its first answer is not taken for new runs. */
    val runs: StateFlow<List<OpenLinkRunDynamics>?> =
        dao.observeSince(System.currentTimeMillis() - WINDOW.toMillis())
            .map(::linkRunDynamics)
            .stateIn(appScope, SharingStarted.Eagerly, null)

    private companion object {
        val WINDOW: Duration = Duration.ofDays(90)
    }
}

/**
 * What a client is told when [after] holds minutes [before] did not (a run's dynamics arrived, or
 * more of them): a write of `ExerciseSession` over those runs, as the spec has it, so it reads
 * `getRunDynamics` again. Null when nothing came.
 */
internal fun dynamicsWritten(before: List<OpenLinkRunDynamics>, after: List<OpenLinkRunDynamics>): OpenLinkDataWritten? {
    val known = before.associate { (it.deviceId to it.workoutStartMillis) to it.minutes.size }
    val grown = after.filter { (known[it.deviceId to it.workoutStartMillis] ?: 0) < it.minutes.size }
    if (grown.isEmpty()) return null
    return OpenLinkDataWritten(
        recordTypes = setOf(EXERCISE_SESSION),
        fromMillis = grown.minOf { it.workoutStartMillis },
        toMillis = grown.maxOf { run -> run.minutes.maxOf { it.startMillis } + 60_000L },
        deviceId = grown.map { it.deviceId }.distinct().singleOrNull(),
    )
}

private const val EXERCISE_SESSION = "ExerciseSession"

/** Pure, for the tests: the rows grouped into runs by device and start, oldest run first. */
internal fun linkRunDynamics(rows: List<RunDynamicsMinuteEntity>): List<OpenLinkRunDynamics> =
    rows.groupBy { it.deviceId to it.workoutStartMillis }
        .map { (key, minutes) ->
            OpenLinkRunDynamics(
                workoutStartMillis = key.second,
                deviceId = key.first,
                minutes = minutes.sortedBy { it.minuteMillis }.map { it.toLink() },
            )
        }
        .sortedBy { it.workoutStartMillis }

private fun RunDynamicsMinuteEntity.toLink() = OpenLinkRunDynamics.Minute(
    startMillis = minuteMillis,
    steps = steps,
    cadenceSpm = cadence10 / 10.0,
    stepTimeCvPercent = stepCv10 / 10.0,
    contactMs = contact10?.div(10.0),
    flightMs = flight10?.div(10.0),
    impactG = impact100 / 100.0,
    swingDeg = swing10?.div(10.0),
    forearmTiltDeg = tilt10?.div(10.0),
    impactAsymmetryPercent = impactAsymmetry10?.div(10.0),
    contactAsymmetryPercent = contactAsymmetry10?.div(10.0),
)
