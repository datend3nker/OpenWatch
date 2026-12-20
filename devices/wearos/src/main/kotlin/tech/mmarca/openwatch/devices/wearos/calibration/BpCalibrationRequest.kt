package tech.mmarca.openwatch.devices.wearos.calibration

import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.repository.contract.DeviceStateRepository
import tech.mmarca.openwatch.wearlink.WearLinkBpCalibration

/** Where the phone's request for a pulse-wave window stands ([WearLinkBpCalibration]). */
enum class BpCalibrationRequestState {
    /** No request, or the last one is old, or a cuff reading has been paired since. */
    NONE,

    /** The watch took the request; the wearer has not been paired with a cuff reading yet. */
    REQUESTED,
}

/**
 * The request the phone made to the watch to take the pulse-wave window of a cuff comparison: the minute it was
 * made, kept in the watch's own state. It only remembers; the watch asks the wearer, and the window and the cuff
 * reading arrive as they always do ([BpCalibrationPairs]).
 */
@Singleton
class BpCalibrationRequest(private val state: DeviceStateRepository, private val clock: () -> Long) {
    @Inject
    constructor(state: DeviceStateRepository) : this(state, System::currentTimeMillis)

    /** The value to send the watch for a request made now, remembered as made. */
    fun begin(deviceId: String): String {
        val now = clock()
        state.put(deviceId, KEY, now.toString())
        return WearLinkBpCalibration.format(now)
    }

    /** The request is open for [REQUEST_MILLIS], and until a cuff reading made after it has a pair. */
    fun state(deviceId: String, pairs: List<BpCalibrationPair>): BpCalibrationRequestState {
        val at = state.get(deviceId, KEY)?.toLongOrNull() ?: return BpCalibrationRequestState.NONE
        val now = clock()
        if (now - at !in 0..REQUEST_MILLIS || pairs.any { it.pair.cuff.atMillis >= at }) return BpCalibrationRequestState.NONE
        return BpCalibrationRequestState.REQUESTED
    }

    /** Forgets a request the watch did not take, so the card does not say it was sent. */
    fun cancel(deviceId: String) = state.put(deviceId, KEY, null)

    companion object {
        const val KEY = "bp.request"

        /** As long as the watch's notification stays. */
        const val REQUEST_MILLIS = 30 * 60_000L
    }
}
