package tech.mmarca.openwatch.data.repository.contract

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording

/**
 * Where the Wear OS sync keeps a watch's ECGs, which no Health Connect type holds: the app's tables
 * in `:core:data`, which the watch's panel and OpenLink read. A recording or a chunk stored again
 * replaces itself.
 */
interface WearOsEcgRepository {
    suspend fun storeRecordings(deviceId: String, recordings: List<WearLinkEcgRecording>)

    suspend fun storeChunks(deviceId: String, chunks: List<WearLinkEcgChunk>)

    /** The watch's ECGs, newest first. */
    fun observe(deviceId: String): Flow<List<WearLinkEcgRecording>>

    /**
     * A recording's trace in millivolts, [WearLinkEcgRecording.sampleCount] long, each chunk at its
     * time and NaN for a sample not got or not here; empty when none of it is here.
     */
    suspend fun trace(deviceId: String, recording: WearLinkEcgRecording): FloatArray

    /** Keeps nothing: a sync built without the database. */
    object None : WearOsEcgRepository {
        override suspend fun storeRecordings(deviceId: String, recordings: List<WearLinkEcgRecording>) = Unit

        override suspend fun storeChunks(deviceId: String, chunks: List<WearLinkEcgChunk>) = Unit

        override fun observe(deviceId: String): Flow<List<WearLinkEcgRecording>> = flowOf(emptyList())

        override suspend fun trace(deviceId: String, recording: WearLinkEcgRecording): FloatArray = FloatArray(0)
    }
}
