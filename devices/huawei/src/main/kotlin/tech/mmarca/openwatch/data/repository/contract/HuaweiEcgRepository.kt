package tech.mmarca.openwatch.data.repository.contract

import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording

/**
 * Where a band's ECGs are kept: the tables a Wear OS watch's go to, which OpenLink reads for the
 * apps that show them. A recording or a chunk stored again replaces itself. The app implements it.
 */
interface HuaweiEcgRepository {
    /** The start of the newest ECG kept for [deviceId], in epoch milliseconds; null for none. */
    suspend fun latestStart(deviceId: String): Long?

    suspend fun store(deviceId: String, recordings: List<WearLinkEcgRecording>, chunks: List<WearLinkEcgChunk>)
}
