package tech.mmarca.openwatch.wear.workout

import tech.mmarca.openwatch.wearlink.WorkoutSport
import tech.mmarca.openwatch.wearlink.Page
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WearLinkWorkoutLines

/**
 * The rows a workout is kept in. The watch app's `MetricStore` holds them on the watch
 * (`MetricStoreWorkoutRows`); a test holds them in memory.
 */
interface WorkoutRows {
    fun putPoint(point: WearLinkWorkout.RoutePoint)
    fun points(fromMillis: Long, toMillis: Long): List<WearLinkWorkout.RoutePoint>
    fun deletePoints(fromMillis: Long, toMillis: Long)

    /** False when the write failed. */
    fun putPauses(pauses: List<WearLinkWorkout.Pause>): Boolean
    fun pauses(fromMillis: Long, toMillis: Long): List<WearLinkWorkout.Pause>

    /** False when the write failed. */
    fun putSegments(segments: List<WearLinkWorkout.Segment>): Boolean
    fun segments(fromMillis: Long, toMillis: Long): List<WearLinkWorkout.Segment>

    /** False when the write failed. A header already stored at its start stays. */
    fun putHeader(workout: WearLinkWorkout): Boolean

    /** Writes [workout]'s header over the one stored at its start, as one row. False when the write failed. */
    fun replaceHeader(workout: WearLinkWorkout): Boolean

    /** Headers started after [sinceMillis], oldest first, at most [limit], and whether more are stored. */
    fun headers(sinceMillis: Long, limit: Int): Page<WearLinkWorkout>
    fun checkpoint(): String?
    fun setCheckpoint(text: String)
    fun clearCheckpoint()
    fun prune(nowMillis: Long)
}

/**
 * Keeps workouts: route points as they arrive, a checkpoint while one runs,
 * and the header and pauses once it is finished. A workout whose app was
 * killed is finished from its checkpoint by [recover].
 */
class WorkoutStore(private val rows: WorkoutRows) {

    fun savePoint(point: WearLinkWorkout.RoutePoint) = rows.putPoint(point)

    fun saveCheckpoint(checkpoint: WorkoutCheckpoint) = rows.setCheckpoint(checkpoint.encode())

    /**
     * Saves [workout], or drops its route when it is shorter than [MIN_SAVED_MILLIS]: a workout
     * started by a slip is not worth a record. Returns whether it was kept. One whose pauses or
     * header could not be written is not kept now and keeps its checkpoint, so [recover] saves it
     * at the next start.
     */
    fun finish(workout: WearLinkWorkout, nowMillis: Long): Boolean {
        val kept = workout.endMillis - workout.startMillis >= MIN_SAVED_MILLIS
        if (kept) {
            val saved = rows.putPauses(workout.pauses) && rows.putHeader(workout.copy(pauses = emptyList(), route = emptyList()))
            if (!saved) return false
        } else {
            rows.deletePoints(workout.startMillis, workout.endMillis)
        }
        rows.clearCheckpoint()
        rows.prune(nowMillis)
        return kept
    }

    /**
     * Saves the workout a killed app left, ending where its last checkpoint was written, and
     * returns it; null when none was running or its checkpoint cannot be read.
     */
    fun recover(nowMillis: Long): WearLinkWorkout? {
        val checkpoint = WorkoutCheckpoint.decode(rows.checkpoint())
        if (checkpoint == null) {
            rows.clearCheckpoint()
            return null
        }
        val sport = WorkoutSport.fromId(checkpoint.sportId)
        val end = WorkoutTracker.limitedEnd(checkpoint.startMillis, checkpoint.savedMillis)
        val open = checkpoint.pausedSince?.takeIf { it < end }
        val workout = WearLinkWorkout(
            startMillis = checkpoint.startMillis,
            endMillis = end,
            exerciseType = (sport ?: WorkoutSport.OTHER_WORKOUT).exerciseType,
            steps = checkpoint.steps,
            distanceMetres = checkpoint.distanceMetres,
            ascentDecimetres = checkpoint.ascentDecimetres,
            pauses = WorkoutTracker.clipPauses(
                (checkpoint.pauses + listOfNotNull(open?.let { WearLinkWorkout.Pause(it, end) })).take(WearLinkWorkoutLines.MAX_PAUSES),
                end,
            ),
            route = WorkoutTracker.thinned(rows.points(checkpoint.startMillis, end)),
            goal = checkpoint.goal,
            sportId = sport?.headerId,
        )
        return workout.takeIf { finish(it, nowMillis) }
    }

    /**
     * Adds [millilitres] of sweat loss to the stored header of the workout that began at [startMillis], in place:
     * the row at that start is rewritten, never a second one added. False when no such workout is stored or the
     * write failed.
     */
    fun setSweatLoss(startMillis: Long, millilitres: Int): Boolean {
        val header = rows.headers(startMillis - 1, 1).items.firstOrNull()?.takeIf { it.startMillis == startMillis } ?: return false
        return rows.replaceHeader(header.copy(sweatLossMl = millilitres, pauses = emptyList(), route = emptyList()))
    }

    /**
     * Adds the [segments] the sport analysis found (a pool swim's lengths, a machine's minutes) to the
     * workout that began at [startMillis], and a swim's [distanceMetres] to its header, rewritten in
     * place. False when no such workout is stored or a write failed.
     */
    fun setSegments(startMillis: Long, segments: List<WearLinkWorkout.Segment>, distanceMetres: Int? = null): Boolean {
        val header = rows.headers(startMillis - 1, 1).items.firstOrNull()?.takeIf { it.startMillis == startMillis } ?: return false
        if (!rows.putSegments(segments.take(WearLinkWorkoutLines.MAX_SEGMENTS))) return false
        return rows.replaceHeader(header.copy(distanceMetres = distanceMetres ?: header.distanceMetres, pauses = emptyList(), route = emptyList()))
    }

    /** The latest end of the workouts started after [sinceMillis], from the headers alone: no route is read. */
    fun latestEnd(sinceMillis: Long, limit: Int): Long? = rows.headers(sinceMillis, limit).items.maxOfOrNull { it.endMillis }

    /** The points stored for the workout that began at [startMillis], for a tracker taking over after a restart. */
    fun pointsSince(startMillis: Long, untilMillis: Long): List<WearLinkWorkout.RoutePoint> = rows.points(startMillis, untilMillis)

    /** The workouts begun after [sinceMillis], oldest first, at most [limit]: header and pauses, without segments and route. */
    fun headersWithPauses(sinceMillis: Long, limit: Int): List<WearLinkWorkout> =
        rows.headers(sinceMillis, limit).items.map { it.copy(pauses = rows.pauses(it.startMillis, it.endMillis)) }

    /**
     * What `WO_SINCE` answers: whole workouts, each with its pauses, its analysed segments and its
     * route, thinned to what the link carries ([WorkoutTracker.thinned]). The page ends before the
     * workout that began at [heldFromMillis], whose header is still to be completed: the phone's
     * cursor moves past every workout it is handed, so that one and those after it wait.
     */
    fun workoutsSince(sinceMillis: Long, limit: Int, heldFromMillis: Long? = null): Page<WearLinkWorkout> {
        val headers = rows.headers(sinceMillis, limit)
        val shown = if (heldFromMillis == null) headers.items else headers.items.takeWhile { it.startMillis < heldFromMillis }
        val page = shown.map { header ->
            header.copy(
                pauses = rows.pauses(header.startMillis, header.endMillis),
                segments = rows.segments(header.startMillis, header.endMillis),
                route = WorkoutTracker.thinned(rows.points(header.startMillis, header.endMillis)),
            )
        }
        return Page(page, headers.more && shown.size == headers.items.size)
    }

    companion object {
        /** A workout shorter than this is dropped on stopping. */
        const val MIN_SAVED_MILLIS: Long = 30_000
    }
}
