package tech.mmarca.openwatch.wear

import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * Whether a finished synced hold kept its minutes whole. A watch's sensor list can promise what its
 * hub does not do, so the watch is judged by the rows it stored: a minute with none, or a sparse one,
 * is lost.
 */
object SyncedHoldCheck {
    private const val MINUTE_MILLIS = 60_000L

    /** The last minutes of a hold are left out: they may still wait for a batch, or the watch was taken off. */
    const val TAIL_MINUTES = 10

    /** A shorter stretch says too little. */
    const val MIN_MINUTES = 60

    /** Null when the hold was too short to judge; false when more than one minute in 20 was lost. */
    fun whole(fromMillis: Long, untilMillis: Long, rows: List<WearLinkProtocol.SleepMinute>): Boolean? {
        val first = (fromMillis / MINUTE_MILLIS + 1) * MINUTE_MILLIS
        val end = (untilMillis / MINUTE_MILLIS - TAIL_MINUTES) * MINUTE_MILLIS
        val minutes = (end - first) / MINUTE_MILLIS
        if (minutes < MIN_MINUTES) return null
        val kept = rows.count { it.epochMillis in first until end && !it.hasFlag(WearLinkProtocol.FLAG_SPARSE) }
        return (minutes - kept) * 20 <= minutes
    }
}
