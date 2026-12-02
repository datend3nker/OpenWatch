package tech.mmarca.openwatch.wear.workout

import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.MetricStore
import tech.mmarca.openwatch.wear.WearMetrics
import tech.mmarca.openwatch.wearlink.WearLinkWorkout
import tech.mmarca.openwatch.wearlink.WorkoutSport

/**
 * Once a run is saved: its dynamics from the motion file ([RunDynamicsFile]) into the store, a row
 * a minute ([WearMetrics.RUN_DYNAMICS]), on a thread of its own since it reads tens of megabytes.
 * The file goes afterwards unless the raw readings are kept on purpose. A failure stores nothing;
 * the workout is saved all the same.
 */
internal class RunDynamicsJob(private val store: MetricStore, private val debug: DebugProtocol) {

    fun start(file: File, workout: WearLinkWorkout, keepFile: Boolean) {
        Thread({ run(file, workout, keepFile) }, "RunDynamics").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    private fun run(file: File, workout: WearLinkWorkout, keepFile: Boolean) {
        val began = System.currentTimeMillis()
        val minutes = try {
            GZIPInputStream(file.inputStream().buffered()).bufferedReader().useLines { lines ->
                RunDynamicsFile.analyze(lines, workout.startMillis, workout.pauses.map { it.startMillis..it.endMillis })
            }
        } catch (e: IOException) {
            debug.event("Workout", "dynamicsFailed", "error" to e.javaClass.simpleName)
            null
        } catch (e: RuntimeException) {
            debug.event("Workout", "dynamicsFailed", "error" to e.javaClass.simpleName)
            null
        }
        val stored = minutes?.let { store.putAll(WearMetrics.RUN_DYNAMICS, it) } == true
        debug.event("Workout", "dynamics", "minutes" to (minutes?.size ?: -1), "stored" to stored, "ms" to System.currentTimeMillis() - began)
        if (!keepFile) file.delete()
    }

    companion object {
        /** The sports whose motion makes running dynamics: a run outdoors or on a treadmill. */
        val SPORTS: Set<WorkoutSport> = setOf(WorkoutSport.RUNNING, WorkoutSport.TREADMILL)
    }
}
