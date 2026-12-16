package tech.mmarca.openwatch.link

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.mmarca.openlink.OpenLinkEcgRecording
import tech.mmarca.openwatch.core.performance.ApplicationScope
import tech.mmarca.openwatch.data.local.wearos.EcgDao
import tech.mmarca.openwatch.data.local.wearos.EcgRecordingEntity
import tech.mmarca.openwatch.data.local.wearos.EcgTraceChunkEntity

/**
 * The ECGs the watches sent of the last [WINDOW] (from the app's start), with their traces, as
 * OpenLink hands them on: kept as a StateFlow, so the binder thread reads them from memory. Half
 * a minute's trace is 30 KB; a recording a day for the window is under 3 MB. Null until the
 * database's first read is in.
 */
@Singleton
class LinkEcgRecordings @Inject constructor(
    dao: EcgDao,
    @ApplicationScope appScope: CoroutineScope,
) {
    val recordings: StateFlow<List<OpenLinkEcgRecording>?> = run {
        val since = System.currentTimeMillis() - WINDOW.toMillis()
        combine(dao.observeSince(since), dao.observeChunksSince(since), hourly()) { recordings, chunks, _ ->
            linkEcgRecordings(recordings, chunks, System.currentTimeMillis())
        }.stateIn(appScope, SharingStarted.Eagerly, null)
    }

    private val firstRead = CountDownLatch(1).also { latch ->
        appScope.launch { recordings.filterNotNull().first(); latch.countDown() }
    }

    /**
     * The recordings, for the binder thread. Right after the process starts, the database's first
     * read may not be in yet: the call waits for it, up to [FIRST_READ_WAIT], so a client binding a
     * cold app is not told there are none. A binder thread, never the main one, waits here.
     */
    fun current(): List<OpenLinkEcgRecording> {
        recordings.value?.let { return it }
        firstRead.await(FIRST_READ_WAIT.toMillis(), TimeUnit.MILLISECONDS)
        return recordings.value.orEmpty()
    }

    /** A tick each hour, so a recording held back for its trace is let go when its time is up, whatever the database does. */
    private fun hourly() = flow {
        while (true) {
            emit(Unit)
            delay(RECHECK.toMillis())
        }
    }

    private companion object {
        val RECHECK: Duration = Duration.ofHours(1)
        val WINDOW: Duration = Duration.ofDays(90)
        val FIRST_READ_WAIT: Duration = Duration.ofSeconds(5)
    }
}

/**
 * Pure, for the tests: each recording with its trace laid out from its chunks, oldest first. A
 * sample no chunk holds is missing.
 *
 * A recording whose chunks do not yet cover its samples is held back while it is younger than
 * [INCOMPLETE_HOLD], and every one after it with it: its trace may still come (the watch finished
 * it between a sync's two pulls, or the chunks' table has not caught up with the recordings'), and
 * a client pages by start time, so one handed out without it would never be asked for again.
 * Older, it is answered with what is here, the rest missing.
 */
internal fun linkEcgRecordings(
    recordings: List<EcgRecordingEntity>,
    chunks: List<EcgTraceChunkEntity>,
    nowMillis: Long,
): List<OpenLinkEcgRecording> {
    val byRecording = chunks.groupBy { it.deviceId to it.recordingMillis }
    val sorted = recordings.sortedBy { it.startMillis }
    val held = sorted.indexOfFirst { recording ->
        val samples = byRecording[recording.deviceId to recording.startMillis].orEmpty().sumOf { it.microvolts.size / Short.SIZE_BYTES }
        samples < minOf(recording.sampleCount, OpenLinkEcgRecording.MAX_SAMPLES) &&
            nowMillis - recording.startMillis < INCOMPLETE_HOLD.toMillis()
    }
    return (if (held < 0) sorted else sorted.take(held)).map { recording ->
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

/** How long a recording waits for its trace before it is answered without the rest. */
private val INCOMPLETE_HOLD: Duration = Duration.ofDays(7)
