package tech.mmarca.openwatch.wear.workout

import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import tech.mmarca.healthcalculations.insights.CardioMachine
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.MetricStore
import tech.mmarca.openwatch.wear.WearMetrics
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * Once a workout of [SPORTS] is saved, the sport analysis from its motion file, on a thread of its
 * own since it reads tens of megabytes: a run's dynamics ([RunDynamicsFile]) into the store, a row a
 * minute ([WearMetrics.RUN_DYNAMICS]); a pool swim's lengths and their distance, a rowing machine's,
 * an elliptical's or a stepper's minutes with their strokes or steps, a strength workout's sets with
 * their repetitions ([SegmentFile]) into the workout
 * itself ([WorkoutStore.setSegments]). The file goes afterwards unless the raw readings are kept on
 * purpose. A failure stores nothing; the workout is saved all the same.
 *
 * While a swim, a machine or a strength workout is analysed the phone is not handed it ([heldFrom]): its segments
 * complete the workout, and a phone that took it before would never read them.
 */
internal class SportAnalysisJob(
    private val store: MetricStore,
    private val workouts: WorkoutStore,
    private val debug: DebugProtocol,
) {

    /** The start of the workout whose segments are being found, while one is. Any thread. */
    @Volatile
    var heldFrom: Long? = null
        private set

    /**
     * Holds the swim that began at [startMillis] back from the phone before it is stored, so a `WO_SINCE`
     * answered before [start] does not hand it over without its lengths; [release] when no analysis follows.
     */
    fun expect(startMillis: Long) {
        heldFrom = startMillis
    }

    fun release() {
        heldFrom = null
    }

    fun start(file: File, workout: WearLinkWorkout, sport: WorkoutSport, poolLengthMetres: Int, keepFile: Boolean) {
        val machine = CardioMachine.ofExerciseType(sport.exerciseType)
        if (sport != WorkoutSport.RUNNING && sport != WorkoutSport.TREADMILL) heldFrom = workout.startMillis
        Thread({
            try {
                when {
                    sport == WorkoutSport.SWIMMING_POOL -> swim(file, workout, poolLengthMetres)
                    machine != null -> machine(file, workout, machine)
                    sport == WorkoutSport.STRENGTH_TRAINING -> strength(file, workout)
                    else -> run(file, workout)
                }
            } finally {
                heldFrom = null
                if (!keepFile) file.delete()
            }
        }, "SportAnalysis").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    private fun run(file: File, workout: WearLinkWorkout) {
        val began = System.currentTimeMillis()
        val minutes = read(file) { lines -> RunDynamicsFile.analyze(lines, workout.startMillis, workout.pauses.map { it.startMillis..it.endMillis }) }
        val stored = minutes?.let { store.putAll(WearMetrics.RUN_DYNAMICS, it) } == true
        // Kept for the series' retention: a write is when the old ones go.
        if (stored) store.prune(WearMetrics.RUN_DYNAMICS, System.currentTimeMillis())
        debug.event("Workout", "dynamics", "minutes" to (minutes?.size ?: -1), "stored" to stored, "ms" to System.currentTimeMillis() - began)
    }

    private fun swim(file: File, workout: WearLinkWorkout, poolLengthMetres: Int) {
        val began = System.currentTimeMillis()
        val swim = read(file) { lines ->
            SegmentFile.swim(lines, poolLengthMetres, workout.startMillis..workout.endMillis, workout.pauses.map { it.startMillis..it.endMillis })
        }
        val stored = swim?.let { workouts.setSegments(workout.startMillis, it.lengths, it.distanceMetres) } == true
        debug.event("Workout", "swim", "lengths" to (swim?.lengths?.size ?: -1), "stored" to stored, "ms" to System.currentTimeMillis() - began)
    }

    private fun machine(file: File, workout: WearLinkWorkout, machine: CardioMachine) {
        val began = System.currentTimeMillis()
        val minutes = read(file) { lines ->
            SegmentFile.machine(lines, machine, workout.startMillis..workout.endMillis, workout.pauses.map { it.startMillis..it.endMillis })
        }
        val stored = minutes?.let { workouts.setSegments(workout.startMillis, it) } == true
        debug.event("Workout", "machine", "minutes" to (minutes?.size ?: -1), "stored" to stored, "ms" to System.currentTimeMillis() - began)
    }

    private fun strength(file: File, workout: WearLinkWorkout) {
        val began = System.currentTimeMillis()
        val sets = read(file) { lines ->
            SegmentFile.strength(lines, workout.startMillis..workout.endMillis, workout.pauses.map { it.startMillis..it.endMillis })
        }
        val stored = sets?.let { workouts.setSegments(workout.startMillis, it) } == true
        debug.event("Workout", "strength", "sets" to (sets?.size ?: -1), "stored" to stored, "ms" to System.currentTimeMillis() - began)
    }

    private fun <T> read(file: File, analyze: (Sequence<String>) -> T): T? = try {
        GZIPInputStream(file.inputStream().buffered()).bufferedReader().useLines(analyze)
    } catch (e: IOException) {
        debug.event("Workout", "analysisFailed", "error" to e.javaClass.simpleName)
        null
    } catch (e: RuntimeException) {
        debug.event("Workout", "analysisFailed", "error" to e.javaClass.simpleName)
        null
    }

    companion object {
        /** The sports the analysis reads: a run outdoors or on a treadmill, a pool swim, the cardio machines and strength training. */
        val SPORTS: Set<WorkoutSport> = setOf(
            WorkoutSport.RUNNING,
            WorkoutSport.TREADMILL,
            WorkoutSport.SWIMMING_POOL,
            WorkoutSport.ROWING_MACHINE,
            WorkoutSport.ELLIPTICAL,
            WorkoutSport.STAIR_CLIMBING_MACHINE,
            WorkoutSport.STRENGTH_TRAINING,
        )
    }
}
