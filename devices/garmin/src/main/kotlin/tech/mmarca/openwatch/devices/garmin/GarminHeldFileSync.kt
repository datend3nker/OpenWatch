package tech.mmarca.openwatch.devices.garmin

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * A held link's owner that also asks the FileSync service. A watch that announces over
 * FileSync may name files its legacy directory never lists: a Fenix 6X does so with a workout
 * it recorded away from the phone. So when a legacy pass ends on a link that heard such a
 * notice, one FileSync pull follows on the same link, and what it brings goes to [owner] like
 * any other batch.
 *
 * At most one pull runs, and no sooner than [minInterval] after the last: a watch that
 * announces after every listing must not keep the link pulling.
 */
internal class GarminHeldFileSync(
    private val scope: CoroutineScope,
    private val owner: GarminHeldSyncOwner,
    private val notices: GarminFileSyncNotices,
    /**
     * One pull over the FileSync service, given the keys held and what the legacy directory
     * listed on this link. Null while the link cannot make one: the service needs the V2 transport.
     */
    private val pull: () -> (suspend (Set<String>, Set<Pair<GarminFileType, Long>>) -> List<GarminDownloadedFile>)?,
    private val note: (String) -> Unit = {},
    private val minInterval: Duration = 60.seconds,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : GarminHeldSyncOwner {

    /** A pull is in flight. The forwarder keeps the radio for it, up to its own limit. */
    var running: Boolean = false
        private set

    private var lastPull: TimeMark? = null
    private var saidImpossible = false
    private var closed = false

    /** The link is going: the batch it hands over on its way out starts no pull. */
    fun close() {
        closed = true
    }

    override fun alreadySyncedKeys(): Set<String> = owner.alreadySyncedKeys()

    override suspend fun keep(file: GarminDownloadedFile) = owner.keep(file)

    override fun imported(files: List<GarminDownloadedFile>) {
        owner.imported(files)
        afterLegacyPass()
    }

    override fun needsFullSync() = owner.needsFullSync()

    private fun afterLegacyPass() {
        if (running || closed) return
        // Left pending when it is too soon: the next pass's end asks again.
        if (lastPull?.let { it.elapsedNow() < minInterval } == true) return
        if (!notices.takePending()) return
        val pullNow = pull()
        if (pullNow == null) {
            if (!saidImpossible) note("file-sync not possible transport=v1")
            saidImpossible = true
            return
        }
        running = true
        lastPull = timeSource.markNow()
        scope.launch {
            try {
                val files = pullNow(owner.alreadySyncedKeys(), notices.legacyListed())
                note("file-sync pulled files=${files.size}")
                if (files.isNotEmpty()) owner.imported(files)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                GarminLog.log("[GARMIN-LISTEN] FileSync pull failed: $error")
                note("file-sync failed ${if (error is GarminFileSyncException) "listing" else "other"}")
            } finally {
                running = false
            }
        }
    }

    companion object {
        /** The most files one held pull takes. A sync takes the rest, with its progress and its time limit. */
        const val MAX_FILES = 20
    }
}
