package tech.mmarca.openwatch.devices.wearos

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tech.mmarca.openwatch.devices.core.RecordedWorkoutCommand
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPort
import tech.mmarca.openwatch.devices.core.RecordedWorkoutState
import tech.mmarca.openwatch.devices.core.RecordedWorkoutSummary
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Command
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl.Phase
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * A Wear OS watch records a workout for an app on the phone: the watch app's own workout,
 * steered over `WO_CTL` ([WearLinkWorkoutControl]). A link that fails is no answer (null); a
 * watch app too old for it answers `failed unsupported`.
 */
@Singleton
class WearOsRecordedWorkouts @Inject constructor(
    private val companionManager: WearOsCompanionManager,
    private val linkStore: WearOsLinkStore,
) : RecordedWorkoutPort {

    override fun canRecord(device: BleSensorDevice): Boolean = device.integration == DeviceIntegration.WEAROS

    override val exerciseTypes: Set<Int> = WorkoutSport.entries.mapTo(mutableSetOf()) { it.exerciseType }

    /** From the watch's last hello; a watch app that does not announce it, or one not reached yet, records none. */
    override fun recordsRoute(device: BleSensorDevice): Boolean =
        WearLinkWorkoutControl.CAPABILITY_GPS in linkStore.capabilities(device.address).orEmpty()

    override val routeChanges: Flow<Unit> = linkStore.capabilityChanges.map { }

    override suspend fun control(
        device: BleSensorDevice,
        command: RecordedWorkoutCommand,
        sessionId: String,
        exerciseType: Int,
        background: Boolean,
        known: RecordedWorkoutPhase?,
        goal: String?,
    ): RecordedWorkoutState? {
        // A watch app from before goals refuses a start that carries one, and one from before plans a plan: each gets
        // the start without.
        val announced = linkStore.capabilities(device.address).orEmpty()
        val taken = goal?.takeIf {
            WearLinkWorkoutControl.CAPABILITY_GOAL in announced &&
                (!WearLinkWorkoutControl.isStepsGoal(it) || WearLinkWorkoutControl.CAPABILITY_STEPS in announced)
        }
        val control = WearLinkWorkoutControl.Control(commandOf(command), sessionId, exerciseType, known?.let(::wirePhaseOf), taken)
        val state = try {
            companionManager.controlWorkout(device.address, device.bluetoothName, control, background)
        } catch (error: CancellationException) {
            throw error
        } catch (_: WearOsLinkFailure) {
            null
        } catch (_: SecurityException) {
            // The nearby-devices grant is gone: no link, so no answer.
            null
        } ?: return null
        val summary = state.summary?.let {
            RecordedWorkoutSummary(it.zoneSeconds, it.zoneLowerBoundsBpm, it.trimp, it.recovery1MinBpm, it.recovery2MinBpm)
        }
        return RecordedWorkoutState(phaseOf(state.phase), state.atMillis, reasonOf(state.reason), summary)
    }

    /** The link's reasons are OpenLink's words but one: a start the watch could not carry out is `unsupported` there. */
    private fun reasonOf(reason: String?): String? =
        if (reason == WearLinkWorkoutControl.REASON_NOT_STARTED) WearLinkWorkoutControl.REASON_UNSUPPORTED else reason

    private fun commandOf(command: RecordedWorkoutCommand): Command = when (command) {
        RecordedWorkoutCommand.START -> Command.START
        RecordedWorkoutCommand.PAUSE -> Command.PAUSE
        RecordedWorkoutCommand.RESUME -> Command.RESUME
        RecordedWorkoutCommand.STOP -> Command.STOP
        RecordedWorkoutCommand.STATE -> Command.STATE
        RecordedWorkoutCommand.WATCH -> Command.WATCH
    }

    private fun wirePhaseOf(phase: RecordedWorkoutPhase): Phase = when (phase) {
        RecordedWorkoutPhase.RECORDING -> Phase.RECORDING
        RecordedWorkoutPhase.PAUSED -> Phase.PAUSED
        RecordedWorkoutPhase.STOPPED -> Phase.STOPPED
        RecordedWorkoutPhase.FAILED -> Phase.FAILED
        RecordedWorkoutPhase.NONE -> Phase.NONE
    }

    private fun phaseOf(phase: Phase): RecordedWorkoutPhase = when (phase) {
        Phase.RECORDING -> RecordedWorkoutPhase.RECORDING
        Phase.PAUSED -> RecordedWorkoutPhase.PAUSED
        Phase.STOPPED -> RecordedWorkoutPhase.STOPPED
        Phase.FAILED -> RecordedWorkoutPhase.FAILED
        Phase.NONE -> RecordedWorkoutPhase.NONE
    }
}
