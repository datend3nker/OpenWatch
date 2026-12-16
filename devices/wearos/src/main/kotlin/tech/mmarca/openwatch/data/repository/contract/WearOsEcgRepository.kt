package tech.mmarca.openwatch.data.repository.contract

import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording

/**
 * Where the Wear OS sync keeps a watch's ECGs, which no Health Connect type holds: the app's tables
 * in `:core:data`, which OpenLink reads for the apps that show them. A recording or a chunk stored again
 * replaces itself.
 */
interface WearOsEcgRepository {
    suspend fun storeRecordings(deviceId: String, recordings: List<WearLinkEcgRecording>)

    suspend fun storeChunks(deviceId: String, chunks: List<WearLinkEcgChunk>)

    /** Keeps nothing: a sync built without the database. */
    object None : WearOsEcgRepository {
        override suspend fun storeRecordings(deviceId: String, recordings: List<WearLinkEcgRecording>) = Unit

        override suspend fun storeChunks(deviceId: String, chunks: List<WearLinkEcgChunk>) = Unit
    }
}
