package tech.mmarca.openwatch.data.repository

import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.openwatch.data.local.wearos.EcgDao
import tech.mmarca.openwatch.data.local.wearos.EcgRecordingEntity
import tech.mmarca.openwatch.data.local.wearos.EcgTraceChunkEntity
import tech.mmarca.openwatch.data.repository.contract.WearOsEcgRepository
import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording

/**
 * A watch's ECGs in `ecg_recordings` and `ecg_trace_chunks`, as the link carries them; a recording or
 * chunk stored again replaces its row. A chunk's samples are 16-bit little-endian microvolts,
 * `Short.MIN_VALUE` for one not got, as on the link.
 */
@Singleton
class WearOsEcgRepositoryImpl @Inject constructor(
    private val dao: EcgDao,
) : WearOsEcgRepository {

    override suspend fun storeRecordings(deviceId: String, recordings: List<WearLinkEcgRecording>) {
        if (recordings.isEmpty()) return
        dao.upsertRecordings(
            recordings.map {
                EcgRecordingEntity(
                    deviceId = deviceId,
                    startMillis = it.epochMillis,
                    sampleRateHz = it.sampleRateHz,
                    sampleCount = it.sampleCount,
                    bpm = it.bpm,
                    rhythm = it.rhythm?.name,
                    irregularity1000 = it.irregularity1000,
                    pWave = it.pWave,
                )
            },
        )
    }

    override suspend fun storeChunks(deviceId: String, chunks: List<WearLinkEcgChunk>) {
        if (chunks.isEmpty()) return
        dao.upsertChunks(chunks.map { EcgTraceChunkEntity(deviceId, it.epochMillis, it.recordingMillis, bytes(it.microvolts)) })
    }

    private fun bytes(microvolts: List<Int?>): ByteArray {
        val buffer = ByteBuffer.allocate(microvolts.size * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        microvolts.forEach { buffer.putShort((it ?: Short.MIN_VALUE.toInt()).toShort()) }
        return buffer.array()
    }

}
