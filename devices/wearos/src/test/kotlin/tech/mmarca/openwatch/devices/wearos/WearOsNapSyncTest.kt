package tech.mmarca.openwatch.devices.wearos

import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason
import tech.mmarca.healthcalculations.model.WearMinuteFlags
import tech.mmarca.openwatch.data.repository.HealthRecordStore
import tech.mmarca.openwatch.devices.core.naps.FreshNap
import tech.mmarca.openwatch.devices.core.naps.NapCandidateStore
import tech.mmarca.openwatch.healthconnect.HealthConnectReads

/** What is written for a nap, and what is not: only the confirmed, only for their own watch, and a refused removal is tried again. */
class WearOsNapSyncTest {
    private val t0 = Instant.parse("2030-01-10T12:00:00Z")
    private val now = t0.plusSeconds(5 * 3600)
    private val store = NapCandidateStore(null)
    private val importRepository = mockk<HealthRecordStore>(relaxed = true)
    private val healthConnect = mockk<HealthConnectReads>(relaxed = true)
    private val written = ArrayList<Record>()
    private var autoOn = false
    private var foreign = false
    private var steps: List<WearOsStepMinute>? = emptyList()
    private var workouts: List<ClosedRange<Instant>>? = emptyList()
    private var candidates: List<FreshNap> = emptyList()

    private fun sync() = WearOsNapSync(
        store, WearOsSleepEstimateRemoval(healthConnect, importRepository), { autoOn }, { false },
        { _, _ -> foreign }, { written += it }, { _, _ -> workouts }, { now },
        { _, _ -> candidates }, { WearOsSleepSessionWrites(true) },
    )

    private fun clear(fromMin: Long, toMin: Long) = FreshNap(
        WearOsNapTestData.fresh(t0.plusSeconds(fromMin * 60), toMin - fromMin).reason.copy(deepShare = 1f, sleepVoteShare = 1f, wakeProbability = listOf(0.05f, 0.1f, 0.2f)),
        0,
    )

    private suspend fun run(device: String = "watch-a", salt: String = "s", stepsRead: List<WearOsStepMinute>? = steps) =
        sync().run(device, minutesOf(), t0, salt, WearOsSleepSessionWrites(true), { _, _ -> stepsRead }, writeSessions = true)

    private fun minutesOf() = (0 until 200L).map { WearSleepMinutes.minute(t0.plusSeconds(it * 60), 0f, 55f, ZoneOffset.UTC, flags = WearMinuteFlags.HR_RECORDING) }

    @Test fun `a candidate nobody confirmed is written nowhere`() = runTest {
        candidates = listOf(clear(0, 60))

        assertEquals(0, run())

        assertTrue(written.isEmpty())
        assertEquals(1, store.open(now, "watch-a").size)
    }

    @Test fun `a confirmed nap is written once under its onset's id and again as the same id`() = runTest {
        candidates = listOf(clear(0, 60))
        run()
        store.answer("watch-a", t0, t0.plusSeconds(3600), true, now)

        assertEquals(1, run())
        assertEquals(1, run())

        val ids = written.map { (it as SleepSessionRecord).metadata.clientRecordId }
        assertEquals(2, ids.size)
        assertEquals(1, ids.toSet().size)
        assertTrue(ids.first()!!.startsWith("wearos_nap_"))
    }

    @Test fun `a no removes the session that was written and a refused removal is tried again`() = runTest {
        candidates = listOf(clear(0, 60))
        run()
        store.answer("watch-a", t0, t0.plusSeconds(3600), true, now)
        run()
        store.answer("watch-a", t0, t0.plusSeconds(3600), false, now)
        coEvery { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, any()) } throws IllegalStateException("busy")

        run()
        assertEquals(setOf(t0.toEpochMilli()), store.writtenOnsets("watch-a"))

        coEvery { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, any()) } returns Unit
        run()
        assertTrue(store.writtenOnsets("watch-a").isEmpty())
        coVerify(exactly = 2) { importRepository.deleteImportedRecordsByClientIds(SleepSessionRecord::class, any()) }
    }

    @Test fun `another watch's sync neither writes nor removes this watch's naps`() = runTest {
        candidates = listOf(clear(0, 60))
        run("watch-a")
        store.answer("watch-a", t0, t0.plusSeconds(3600), true, now)
        run("watch-a", salt = "a")
        written.clear()

        candidates = emptyList()
        assertEquals(0, run("watch-b", salt = "b"))

        assertTrue(written.isEmpty())
        assertEquals(1, store.confirmed("watch-a").size)
        assertEquals(setOf(t0.toEpochMilli()), store.writtenOnsets("watch-a"))
    }

    @Test fun `the skip takes a clear nap only with the setting on and its own span's steps and workouts read`() = runTest {
        candidates = listOf(clear(0, 60))
        run()
        assertTrue("setting off: asked", store.confirmed().isEmpty())

        autoOn = true
        assertEquals("steps unreadable: asked", 0, run(stepsRead = null))
        assertTrue(store.confirmed().isEmpty())

        steps = emptyList()
        workouts = null
        run()
        assertTrue("workouts unreadable: asked", store.confirmed().isEmpty())

        workouts = listOf(t0.plusSeconds(1200)..t0.plusSeconds(1800))
        run()
        assertTrue("a workout over it: asked", store.confirmed().isEmpty())

        workouts = emptyList()
        run(stepsRead = listOf(WearOsStepMinute(t0.plusSeconds(600), 5)))
        assertTrue("a step in it: asked", store.confirmed().isEmpty())

        assertEquals(1, run())
        assertTrue(store.confirmed().single().auto)
    }

    @Test fun `an auto-confirmed nap undone by a no is removed and stays refused`() = runTest {
        autoOn = true
        candidates = listOf(clear(0, 60))
        assertEquals(1, run())
        val taken = store.confirmed().single()

        store.answerCandidate(taken.id, false, now)
        run()
        run()

        assertTrue(store.candidates.value.isEmpty())
        assertTrue(store.writtenOnsets("watch-a").isEmpty())
        assertEquals(1, written.size)
    }
}
