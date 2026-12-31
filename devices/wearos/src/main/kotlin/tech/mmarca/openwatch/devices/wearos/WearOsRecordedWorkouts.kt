package tech.mmarca.openwatch.devices.wearos

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import tech.mmarca.openwatch.devices.core.RecordedWorkoutCommand
import tech.mmarca.openwatch.devices.core.RecordedWorkoutFix
import tech.mmarca.openwatch.devices.core.RecordedWorkoutLive
import tech.mmarca.openwatch.devices.core.RecordedWorkoutLiveAnswer
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase
import tech.mmarca.healthcalculations.insights.ShadowReference
import tech.mmarca.openwatch.devices.core.RecordedWorkoutProfile
import tech.mmarca.openwatch.devices.core.RecordedWorkoutShadow
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPort
import tech.mmarca.openwatch.devices.core.RecordedWorkoutState
import tech.mmarca.openwatch.devices.core.RecordedWorkoutSummary
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.domain.model.DeviceIntegration
import tech.mmarca.openwatch.wearlink.WearLinkShadow
import tech.mmarca.openwatch.wearlink.WearLinkStartProfile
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

    /** The snow sports only for a watch app that announces them: an older one refuses their start. */
    override fun exerciseTypes(device: BleSensorDevice): Set<Int> {
        val snow = WearLinkWorkoutControl.CAPABILITY_SNOW in linkStore.capabilities(device.address).orEmpty()
        return WorkoutSport.entries.filter { snow || !(it.savesGps || it.crossCountry) }.mapTo(mutableSetOf()) { it.exerciseType }
    }

    /** From the watch's last hello; a watch app that does not announce it, or one not reached yet, records none. */
    override fun recordsRoute(device: BleSensorDevice): Boolean =
        WearLinkWorkoutControl.CAPABILITY_GPS in linkStore.capabilities(device.address).orEmpty()

    /** From the watch's last hello: a watch app from before the live figures does not announce them, and is never asked. */
    override fun reportsLive(device: BleSensorDevice): Boolean = announces(device, WearLinkWorkoutControl.CAPABILITY_LIVE)

    override fun takesShadow(device: BleSensorDevice): Boolean = announces(device, WearLinkShadow.CAPABILITY)

    override fun takesLap(device: BleSensorDevice): Boolean = announces(device, WearLinkWorkoutControl.CAPABILITY_NEXT)

    private fun announces(device: BleSensorDevice, capability: String): Boolean = capability in linkStore.capabilities(device.address).orEmpty()

    override fun takesPhoneFixes(device: BleSensorDevice): Boolean = announces(device, WearLinkWorkoutControl.CAPABILITY_PHONE_GPS)

    override suspend fun phoneFixes(device: BleSensorDevice, sessionId: String, fixes: List<RecordedWorkoutFix>): Boolean {
        if (fixes.isEmpty() || !takesPhoneFixes(device)) return false
        val control = WearLinkWorkoutControl.Control(
            Command.FIX, sessionId,
            fixes = fixes.map {
                WearLinkWorkoutControl.PhoneFix(it.ageMillis, it.latitude, it.longitude, it.accuracyMeters, it.altitudeMeters, it.speedMetersPerSecond)
            },
        )
        val state = try {
            companionManager.controlWorkout(device.address, device.bluetoothName, control, background = true)
        } catch (error: CancellationException) {
            throw error
        } catch (_: WearOsLinkFailure) {
            null
        } catch (_: SecurityException) {
            null
        }
        return state != null && state.phase != Phase.FAILED
    }

    override val routeChanges: Flow<Unit> = linkStore.capabilityChanges.map { }

    override suspend fun control(
        device: BleSensorDevice,
        command: RecordedWorkoutCommand,
        sessionId: String,
        exerciseType: Int,
        background: Boolean,
        known: RecordedWorkoutPhase?,
        goal: String?,
        profile: RecordedWorkoutProfile?,
        shadow: ShadowReference?,
    ): RecordedWorkoutState? {
        // A watch app from before the lap is not sent one: it would read the command as unknown.
        if (command == RecordedWorkoutCommand.LAP && !takesLap(device)) return null
        // A watch app from before goals refuses a start that carries one, and one from before plans a plan: each gets
        // the start without.
        val announced = linkStore.capabilities(device.address).orEmpty()
        val taken = goal?.takeIf {
            WearLinkWorkoutControl.CAPABILITY_GOAL in announced &&
                (!WearLinkWorkoutControl.isStepsGoal(it) || WearLinkWorkoutControl.CAPABILITY_STEPS in announced)
        }
        // A watch app from before the profile refuses a start with the extra field: it gets the start without. Only a start carries it.
        val sent = profile?.takeIf { command == RecordedWorkoutCommand.START && WearLinkWorkoutControl.CAPABILITY_PROFILE in announced }
            ?.let { WearLinkStartProfile.of(it.maxHeartRateBpm, it.zoneBoundsBpm, it.imperial) }
        val reference = shadow?.takeIf { command == RecordedWorkoutCommand.START && takesShadow(device) }
        val control = WearLinkWorkoutControl.Control(commandOf(command), sessionId, exerciseType, known?.let(::wirePhaseOf), taken, sent, reference)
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
        return stateOf(state)
    }

    override suspend fun live(device: BleSensorDevice, sessionId: String): RecordedWorkoutLiveAnswer? {
        if (!reportsLive(device)) return null
        val answer = try {
            companionManager.liveWorkout(device.address, device.bluetoothName, sessionId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: WearOsLinkFailure) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return null
        return when (answer) {
            is WearLinkWorkoutControl.LiveAnswer.Figures -> RecordedWorkoutLiveAnswer.Figures(answer.live.let {
                RecordedWorkoutLive(
                    elapsedSeconds = it.elapsedSeconds,
                    heartRateBpm = it.heartRateBpm,
                    zone = it.zone,
                    distanceMeters = it.distanceMetres,
                    speedDmPerSecond = it.speedDecimetresPerSecond,
                    altitudeMeters = it.altitudeMetres,
                    stepIndex = it.stepIndex,
                    stepRemainingSeconds = it.stepRemaining,
                    lapCount = it.lapCount,
                    shadow = it.shadow?.let { s -> RecordedWorkoutShadow(s.leadSeconds, s.leadMetres, s.paceDeltaSecPerKm, s.heartRateDeltaBpm, s.powerDeltaWatts) },
                )
            })
            is WearLinkWorkoutControl.LiveAnswer.Unavailable -> RecordedWorkoutLiveAnswer.Over(stateOf(answer.state))
        }
    }

    private fun stateOf(state: WearLinkWorkoutControl.State): RecordedWorkoutState {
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
        RecordedWorkoutCommand.LAP -> Command.LAP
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
