package tech.mmarca.openwatch.wear.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.Page
import tech.mmarca.openwatch.wearlink.WearLinkWorkout

private class MemoryRows : WorkoutRows {
    val points = sortedMapOf<Long, WearLinkWorkout.RoutePoint>()
    val pauseRows = sortedMapOf<Long, WearLinkWorkout.Pause>()
    val headerRows = sortedMapOf<Long, WearLinkWorkout>()
    var checkpointText: String? = null
    var pruned: Long? = null

    /** False makes every header write fail, as a full disk does. */
    var writable = true

    override fun putPoint(point: WearLinkWorkout.RoutePoint) { points.putIfAbsent(point.epochMillis, point) }
    override fun points(fromMillis: Long, toMillis: Long) = points.values.filter { it.epochMillis in fromMillis..toMillis }
    override fun deletePoints(fromMillis: Long, toMillis: Long) { points.keys.removeAll { it in fromMillis..toMillis } }
    override fun putPauses(pauses: List<WearLinkWorkout.Pause>): Boolean {
        pauses.forEach { pauseRows.putIfAbsent(it.startMillis, it) }
        return true
    }
    override fun pauses(fromMillis: Long, toMillis: Long) = pauseRows.values.filter { it.startMillis in fromMillis..toMillis }
    val lengthRows = sortedMapOf<Long, WearLinkWorkout.Segment>()
    override fun putSegments(segments: List<WearLinkWorkout.Segment>): Boolean {
        segments.forEach { lengthRows[it.startMillis] = it }
        return writable
    }
    override fun segments(fromMillis: Long, toMillis: Long) = lengthRows.values.filter { it.startMillis in fromMillis..toMillis }
    override fun putHeader(workout: WearLinkWorkout): Boolean {
        if (writable) headerRows.putIfAbsent(workout.startMillis, workout)
        return writable
    }
    override fun replaceHeader(workout: WearLinkWorkout): Boolean {
        if (writable) headerRows[workout.startMillis] = workout
        return writable
    }
    override fun headers(sinceMillis: Long, limit: Int): Page<WearLinkWorkout> {
        val after = headerRows.values.filter { it.startMillis > sinceMillis }
        return Page(after.take(limit), after.size > limit)
    }
    override fun checkpoint() = checkpointText
    override fun setCheckpoint(text: String) { checkpointText = text }
    override fun clearCheckpoint() { checkpointText = null }
    override fun prune(nowMillis: Long) { pruned = nowMillis }
}

class WorkoutStoreTest {

    private val t0 = 1_700_000_040_000L
    private val rows = MemoryRows()
    private val store = WorkoutStore(rows)

    private fun point(seconds: Int) = WearLinkWorkout.RoutePoint(t0 + seconds * 1000L, 480_000_000 + seconds, 110_000_000, null, null)

    private fun workout(minutes: Int = 25, pauses: List<WearLinkWorkout.Pause> = emptyList()) =
        WearLinkWorkout(t0, t0 + minutes * 60_000L, 56, 4000, 3210, null, pauses, listOf(point(0), point(5)))

    @Test fun `a finished workout comes back whole with its pauses and its route`() {
        val pause = WearLinkWorkout.Pause(t0 + 60_000, t0 + 90_000)
        val w = workout(pauses = listOf(pause))
        w.route.forEach(store::savePoint)

        assertTrue(store.finish(w, t0 + 2_000_000))

        val page = store.workoutsSince(0, 5)
        assertEquals(listOf(w), page.items)
        assertFalse(page.more)
        assertNull(rows.checkpointText)
        assertEquals(t0 + 2_000_000, rows.pruned)
    }

    @Test fun `a sweat loss is written into the stored header, and only into the workout it belongs to`() {
        val w = workout()
        w.route.forEach(store::savePoint)
        assertTrue(store.finish(w, t0 + 2_000_000))

        assertTrue(store.setSweatLoss(t0, 850))
        assertFalse(store.setSweatLoss(t0 + 1, 900))

        val stored = store.workoutsSince(0, 5).items.single()
        assertEquals(w.copy(sweatLossMl = 850), stored)
    }

    @Test fun `a swim's lengths and their distance come with its workout, and only with it`() {
        val w = workout().copy(route = emptyList(), distanceMetres = null)
        assertTrue(store.finish(w, t0 + 2_000_000))
        val lengths = listOf(
            WearLinkWorkout.Segment(t0 + 10_000, t0 + 40_000, 56, 14),
            WearLinkWorkout.Segment(t0 + 50_000, t0 + 82_000, 56, 15),
        )

        assertTrue(store.setSegments(t0, lengths, 50))
        assertFalse(store.setSegments(t0 + 1, lengths, 50))

        assertEquals(w.copy(distanceMetres = 50, segments = lengths), store.workoutsSince(0, 5).items.single())
    }

    @Test fun `a page cuts at the limit and says more remain`() {
        for (n in 0 until 3) {
            store.finish(workout().copy(startMillis = t0 + n * 3_600_000L, endMillis = t0 + n * 3_600_000L + 600_000L, route = emptyList()), t0)
        }

        val first = store.workoutsSince(0, 2)
        assertEquals(2, first.items.size)
        assertTrue(first.more)
        val rest = store.workoutsSince(first.items.last().startMillis, 2)
        assertEquals(1, rest.items.size)
        assertFalse(rest.more)
    }

    @Test fun `a workout shorter than half a minute is dropped with its route`() {
        val slip = workout().copy(endMillis = t0 + 10_000)
        slip.route.forEach(store::savePoint)

        assertFalse(store.finish(slip, t0 + 20_000))

        assertTrue(store.workoutsSince(0, 5).items.isEmpty())
        assertTrue(rows.points.isEmpty())
    }

    @Test fun `a workout the killed app left is saved where its checkpoint was written`() {
        store.saveCheckpoint(WorkoutCheckpoint("56", t0, t0 + 600_000, true, 1500, 1800, null, emptyList(), null))
        listOf(point(0), point(5), point(700)).forEach(store::savePoint)

        val saved = store.recover(t0 + 9_000_000)!!

        assertEquals(t0 + 600_000, saved.endMillis)
        assertEquals(56, saved.exerciseType)
        assertEquals(1500, saved.distanceMetres)
        assertEquals(1800, saved.steps)
        assertEquals(listOf(point(0), point(5)), saved.route)
        assertEquals(listOf(saved.copy(route = emptyList())), store.workoutsSince(0, 5).items.map { it.copy(route = emptyList()) })
        assertNull(rows.checkpointText)
    }

    @Test fun `a workout killed while paused ends its pause at the checkpoint`() {
        store.saveCheckpoint(WorkoutCheckpoint("70", t0, t0 + 600_000, false, null, null, null, emptyList(), t0 + 400_000))

        val saved = store.recover(t0 + 9_000_000)!!

        assertEquals(listOf(WearLinkWorkout.Pause(t0 + 400_000, t0 + 600_000)), saved.pauses)
        assertEquals(70, saved.exerciseType)
        assertNull(saved.distanceMetres)
    }

    @Test fun `a sport this build does not know is saved as another workout`() {
        store.saveCheckpoint(WorkoutCheckpoint("swim", t0, t0 + 600_000, false, null, null, null, emptyList(), null))

        assertEquals(0, store.recover(t0 + 9_000_000)!!.exerciseType)
    }

    @Test fun `a workout whose header cannot be written keeps its checkpoint for the next start`() {
        val checkpoint = WorkoutCheckpoint("56", t0, t0 + 600_000, false, null, null, null, emptyList(), null)
        store.saveCheckpoint(checkpoint)
        rows.writable = false

        assertFalse(store.finish(workout(), t0 + 2_000_000))
        assertEquals(checkpoint.encode(), rows.checkpointText)
        assertNull(rows.pruned)

        rows.writable = true
        assertEquals(t0 + 600_000, store.recover(t0 + 9_000_000)?.endMillis)
        assertNull(rows.checkpointText)
    }

    @Test fun `with no checkpoint, or one that cannot be read, nothing is recovered`() {
        assertNull(store.recover(t0))
        rows.checkpointText = "garbage"
        assertNull(store.recover(t0))
        assertNull(rows.checkpointText)
    }

    @Test fun `a long workout goes to the phone with its whole route, thinned to what the link carries`() {
        val long = WearLinkWorkout(t0, t0 + 14 * 3_600_000L, 56, null, null, null)
        val stored = List(10_000) { WearLinkWorkout.RoutePoint(t0 + it * 5_000L, 480_000_000 + it, 110_000_000, null, null) }
        stored.forEach(store::savePoint)
        assertTrue(store.finish(long, long.endMillis))

        val route = store.workoutsSince(t0 - 1, 1).items.single().route

        assertEquals(5_001, route.size)
        assertEquals(stored.first(), route.first())
        assertEquals(stored.last(), route.last())
    }

    @Test fun `a workout whose header is still to be completed waits, with those after it`() {
        val first = WearLinkWorkout(t0, t0 + 60_000, 56, null, null, null)
        val held = WearLinkWorkout(t0 + 120_000, t0 + 180_000, 56, null, null, null)
        val later = WearLinkWorkout(t0 + 240_000, t0 + 300_000, 56, null, null, null)
        listOf(first, held, later).forEach { assertTrue(store.finish(it, it.endMillis)) }

        val page = store.workoutsSince(t0 - 1, 10, heldFromMillis = held.startMillis)

        assertEquals(listOf(t0), page.items.map { it.startMillis })
        assertFalse(page.more)
        assertEquals(3, store.workoutsSince(t0 - 1, 10).items.size)
    }
}
