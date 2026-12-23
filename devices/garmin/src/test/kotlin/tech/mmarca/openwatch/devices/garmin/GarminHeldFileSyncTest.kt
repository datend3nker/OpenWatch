package tech.mmarca.openwatch.devices.garmin

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The held link's FileSync pull: when it follows a legacy pass, and when it must not. */
@OptIn(ExperimentalCoroutinesApi::class)
class GarminHeldFileSyncTest {

    private class Owner(var held: Set<String> = emptySet()) : GarminHeldSyncOwner {
        val batches = mutableListOf<List<GarminDownloadedFile>>()
        var fullSyncs = 0

        override fun alreadySyncedKeys(): Set<String> = held

        override suspend fun keep(file: GarminDownloadedFile) = Unit

        override fun imported(files: List<GarminDownloadedFile>) {
            batches += files
        }

        override fun needsFullSync() {
            fullSyncs++
        }
    }

    private fun file(type: GarminFileType = GarminFileType.ACTIVITY) = GarminDownloadedFile(
        entry = GarminDirectoryEntry(
            fileIndex = 7,
            type = type,
            fileNumber = GarminDirectoryEntry.UNSET_FILE_NUMBER,
            specificFlags = 0,
            fileFlags = 0,
            fileSize = 3,
            fileDate = null,
        ),
        bytes = byteArrayOf(1, 2, 3),
    )

    /** A FileSync "new files" notice, as the watch's message. */
    private fun GarminFileSyncNotices.announce() {
        val service = ProtobufWriter().nested(12, ByteArray(0)).toBytes()
        read(ProtobufWriter().nested(GarminSmartService.FILE_SYNC, service).toBytes())
    }

    private class Fixture(
        val held: GarminHeldFileSync,
        val owner: Owner,
        val notices: GarminFileSyncNotices,
        val pulls: MutableList<Pair<Set<String>, Set<Pair<GarminFileType, Long>>>>,
        val notes: MutableList<String>,
    )

    private fun TestScope.fixture(
        canPull: Boolean = true,
        result: suspend () -> List<GarminDownloadedFile> = { emptyList() },
    ): Fixture {
        val owner = Owner()
        val notices = GarminFileSyncNotices()
        val pulls = mutableListOf<Pair<Set<String>, Set<Pair<GarminFileType, Long>>>>()
        val notes = mutableListOf<String>()
        val pull: suspend (Set<String>, Set<Pair<GarminFileType, Long>>) -> List<GarminDownloadedFile> = { keys, legacy ->
            pulls += keys to legacy
            result()
        }
        val held = GarminHeldFileSync(
            scope = backgroundScope,
            owner = owner,
            notices = notices,
            pull = { pull.takeIf { canPull } },
            note = { notes += it },
            timeSource = testScheduler.timeSource,
        )
        return Fixture(held, owner, notices, pulls, notes)
    }

    @Test
    fun `a legacy pass on a link that heard a notice is followed by one pull, and its files go to the owner`() = runTest {
        val workout = file()
        val f = fixture { listOf(workout) }
        f.owner.held = setOf("128/32/5/1000/64")
        f.notices.listed(listOf(file(GarminFileType.MONITOR).entry))
        f.notices.announce()

        f.held.imported(emptyList())
        runCurrent()

        // The pull is told what is held and what the directory listed, to leave both out.
        assertEquals(listOf(setOf("128/32/5/1000/64") to setOf(GarminFileType.MONITOR to 3L)), f.pulls)
        assertEquals(listOf(emptyList(), listOf(workout)), f.owner.batches)
        assertEquals(listOf("file-sync pulled files=1"), f.notes)
        assertFalse(f.held.running)
    }

    @Test
    fun `a legacy pass with no notice asks nothing`() = runTest {
        val f = fixture()

        f.held.imported(listOf(file()))
        runCurrent()

        assertTrue(f.pulls.isEmpty())
        assertEquals(1, f.owner.batches.size)
    }

    @Test
    fun `a watch that announces after every listing is asked once a minute at most`() = runTest {
        val f = fixture()
        f.notices.announce()
        f.held.imported(emptyList())
        runCurrent()

        f.notices.announce()
        f.held.imported(emptyList())
        runCurrent()
        assertEquals(1, f.pulls.size)

        // The notice is not lost: the first pass after the minute asks.
        advanceTimeBy(61.seconds)
        f.held.imported(emptyList())
        runCurrent()
        assertEquals(2, f.pulls.size)
    }

    @Test
    fun `a pull in flight holds the radio and is not doubled`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val f = fixture {
            gate.await()
            emptyList()
        }
        f.notices.announce()
        f.held.imported(emptyList())
        runCurrent()
        assertTrue(f.held.running)

        f.notices.announce()
        f.held.imported(emptyList())
        runCurrent()
        assertEquals(1, f.pulls.size)

        gate.complete(Unit)
        runCurrent()
        assertFalse(f.held.running)
    }

    @Test
    fun `a link without the V2 transport says so once and goes on`() = runTest {
        val f = fixture(canPull = false)

        repeat(2) {
            f.notices.announce()
            f.held.imported(emptyList())
            runCurrent()
        }

        assertEquals(listOf("file-sync not possible transport=v1"), f.notes)
        assertEquals(2, f.owner.batches.size)
    }

    @Test
    fun `a failed listing is noted and the next notice asks again`() = runTest {
        var fail = true
        val f = fixture {
            if (fail) throw GarminFileSyncException("file-list response timed out")
            emptyList()
        }
        f.notices.announce()
        f.held.imported(emptyList())
        runCurrent()
        assertEquals(listOf("file-sync failed listing"), f.notes)
        assertFalse(f.held.running)

        fail = false
        advanceTimeBy(61.seconds)
        f.notices.announce()
        f.held.imported(emptyList())
        runCurrent()
        assertEquals(2, f.pulls.size)
    }

    @Test
    fun `a closing link's last batch starts no pull, and a full sync is passed on`() = runTest {
        val f = fixture()
        f.notices.announce()
        f.held.close()

        f.held.imported(listOf(file()))
        f.held.needsFullSync()
        runCurrent()

        assertTrue(f.pulls.isEmpty())
        assertEquals(1, f.owner.fullSyncs)
    }
}
