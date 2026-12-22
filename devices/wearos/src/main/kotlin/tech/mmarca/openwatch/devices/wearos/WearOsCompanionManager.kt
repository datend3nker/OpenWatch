package tech.mmarca.openwatch.devices.wearos

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import tech.mmarca.openwatch.wearlink.WearLinkSettings
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutControl

/**
 * High-level manager to query whether a Wear OS watch is paired and whether
 * the OpenWatch Wear OS app on it answers, and to follow its live heart rate.
 */
@Singleton
class WearOsCompanionManager @Inject constructor(
    private val nodePort: WearOsNodePort,
) {
    /** Throws [SecurityException] when the Bluetooth permission is missing. */
    suspend fun checkWearOsWatchStatus(
        targetAddress: String? = null,
        targetName: String? = null,
    ): WearOsCompanionStatus = nodePort.checkStatus(targetAddress, targetName)

    /** The watch's own settings, or null when it cannot serve them. Throws [WearOsLinkFailure]. */
    suspend fun watchSettings(targetAddress: String?, targetName: String?): Map<String, String>? =
        nodePort.pullWatchSettings(targetAddress, targetName)

    /** The settings the watch has the phone show, or null when it cannot describe them. Throws [WearOsLinkFailure]. */
    suspend fun describedSettings(targetAddress: String?, targetName: String?): List<WearLinkSettings.Setting>? =
        nodePort.pullDescribedSettings(targetAddress, targetName)

    /**
     * What the watch is built of, as text to show and to send with a report of a watch that
     * records badly ([WearOsHardwareReportText]); null when the watch cannot say. Throws [WearOsLinkFailure].
     */
    suspend fun hardwareReport(targetAddress: String?, targetName: String?): String? =
        nodePort.pullHardwareReport(targetAddress, targetName)?.let(WearOsHardwareReportText::of)

    /** What the watch announced in its last hello: which series it records, which requests it takes. Empty until spoken with. */
    fun watchCapabilities(targetAddress: String?): Set<String> = nodePort.announcedCapabilities(targetAddress)

    /** Changes one of the watch's settings. False when the watch refused it or is not found. */
    suspend fun setWatchSetting(targetAddress: String?, targetName: String?, key: String, value: String): Boolean =
        nodePort.setWatchSetting(targetAddress, targetName, key, value)

    /** See [WearOsNodePort.controlWorkout]. */
    suspend fun controlWorkout(
        targetAddress: String?,
        targetName: String?,
        control: WearLinkWorkoutControl.Control,
        background: Boolean = false,
    ): WearLinkWorkoutControl.State? = nodePort.controlWorkout(targetAddress, targetName, control, background)

    /** See [WearOsNodePort.liveWorkout]. */
    suspend fun liveWorkout(targetAddress: String?, targetName: String?, sessionId: String): WearLinkWorkoutControl.LiveAnswer? =
        nodePort.liveWorkout(targetAddress, targetName, sessionId)

    /**
     * The watch's heart rate as it happens, for as long as it is collected:
     * each reading's bpm, and null whenever the stream pauses (the watch is
     * off the wrist or out of reach, or a sync holds the link). It shares the
     * watch's one link with every other call, in short windows, so a status
     * check or a sync is never refused for it. Ends when the watch app cannot
     * stream or the Bluetooth grant is missing. Nothing is stored; the
     * recorded samples arrive with the next sync.
     */
    fun liveHeartRate(targetAddress: String?, targetName: String?): Flow<Int?> = channelFlow {
        while (true) {
            val supported = try {
                nodePort.liveHeartRate(targetAddress, targetName) { trySend(it.beatsPerMinute) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: WearOsLinkFailure) {
                true
            } catch (_: SecurityException) {
                false
            }
            send(null)
            if (!supported) return@channelFlow
            delay(LIVE_RETRY_MILLIS)
        }
    }

    private companion object {
        /** Off the wrist or out of reach: how long until the next try. */
        const val LIVE_RETRY_MILLIS = 15_000L
    }
}
