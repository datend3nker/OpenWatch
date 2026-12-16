package tech.mmarca.openwatch.link

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import tech.mmarca.openlink.OpenLinkEcgRecording
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.data.local.wearos.EcgDao
import tech.mmarca.openwatch.data.local.wearos.EcgRecordingEntity
import tech.mmarca.openwatch.data.local.wearos.EcgTraceChunkEntity

/**
 * The ECGs the watches sent of the last [WINDOW] (from the app's start), with their traces, as
 * OpenLink hands them on: kept as a StateFlow, so the binder thread reads them from memory. Half
 * a minute's trace is 30 KB; a recording a day for the window is under 3 MB.
 */
@Singleton
class LinkEcgRecordings @Inject constructor(
    dao: EcgDao,
    @ApplicationScope appScope: CoroutineScope,
) {
    val recordings: StateFlow<List<OpenLinkEcgRecording>> = run {
        val since = System.currentTimeMillis() - WINDOW.toMillis()
        combine(dao.observeSince(since), dao.observeChunksSince(since), ::linkEcgRecordings)
            .stateIn(appScope, SharingStarted.Eagerly, emptyList())
    }

    private companion object {
        val WINDOW: Duration = Duration.ofDays(90)
    }
}

/**
 * Pure, for the tests: each recording with its trace laid out from its chunks, oldest first. A
 * sample no chunk holds is missing; a recording whose chunks are not all here yet is answered
 * with what is, the rest missing.
 */
internal fun linkEcgRecordings(recordings: List<EcgRecordingEntity>, chunks: List<EcgTraceChunkEntity>): List<OpenLinkEcgRecording> {
    val byRecording = chunks.groupBy { it.deviceId to it.recordingMillis }
    return recordings.sortedBy { it.startMillis }.map { recording ->
        val trace = ShortArray(minOf(recording.sampleCount, OpenLinkEcgRecording.MAX_SAMPLES)) { OpenLinkEcgRecording.MISSING }
        for (chunk in byRecording[recording.deviceId to recording.startMillis].orEmpty()) {
            val offset = ((chunk.chunkMillis - recording.startMillis) * recording.sampleRateHz / MILLIS_PER_SECOND).toInt()
            val samples = ByteBuffer.wrap(chunk.microvolts).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            for (i in 0 until samples.remaining()) {
                val at = offset + i
                if (at in trace.indices) trace[at] = samples.get(i)
            }
        }
        OpenLinkEcgRecording(
            startMillis = recording.startMillis,
            deviceId = recording.deviceId,
            sampleRateHz = recording.sampleRateHz,
            microvolts = trace,
            bpm = recording.bpm,
            rhythm = OpenLinkEcgRecording.knownRhythm(recording.rhythm),
        )
    }
}

private const val MILLIS_PER_SECOND = 1_000L
