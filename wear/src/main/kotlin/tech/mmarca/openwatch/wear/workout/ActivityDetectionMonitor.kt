package tech.mmarca.openwatch.wear.workout

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.MainActivity
import tech.mmarca.openwatch.wear.MetricStore
import tech.mmarca.openwatch.wear.MovementMinute
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.WatchPreferences
import tech.mmarca.openwatch.wear.WearAppService
import tech.mmarca.openwatch.wear.WearMetrics
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wearlink.WorkoutSport
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * Offers to record a walk or a run the watch sees in its step minutes, or a
 * ride in those and the heart rate ([ActivityDetector]), while no workout runs: a notification ("Looks like a
 * walk") whose Record action starts the workout at the walk's start, so the
 * minutes already walked count ([WorkoutRecorder.start]). Nothing is
 * recorded by itself, and nothing runs for it but a read of the last three
 * hours of step minutes (and, for a ride, of the heart rate since the last
 * offer or workout), on the IO dispatcher, each time the step recorder writes
 * some or, once the phone has sent a maximum heart rate or while a workout it started runs, the heart
 * rate does ([MetricStore.updates]) and at most once a minute: it runs no timer and
 * wakes nothing. A ride writes no steps, so it is the heart rate that wakes it. Off with the
 * `auto_detect` setting.
 *
 * An activity is offered once: [ignoreBefore] moves past it when it is
 * offered, and past every minute during which a workout or its recovery
 * ran, so a walk after a workout, or one the wearer left unanswered, does not
 * come back until a pause in it breaks it. A run at the end of a walk already offered is offered on its own
 * ([ActivityDetector.detectRun]). A workout that starts takes the
 * offer away. With `auto_start_workout` on, the workout starts at once instead of the offer, and ends by itself when
 * the wearer has stopped ([ActivityDetector.ended]), cut to where they did, or where a run took over from it
 * ([ActivityDetector.takeover]); the next look then reads from that end. Notification id 5, channel `detected_activity`. One per
 * process, held by `WearGraph`; the service starts and stops it.
 */
internal class ActivityDetectionMonitor(
    private val context: Context,
    private val store: MetricStore,
    private val debug: DebugProtocol,
    private val settings: () -> WatchPreferences,
    /** A workout runs, or its recovery: nothing is offered, and its minutes are no walk to offer later. */
    private val workoutRunning: () -> Boolean,
    /** When the running workout began, null when unknown: a workout begun after an automatic start is the wearer's own. */
    private val runningStartMillis: () -> Long? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var scope: CoroutineScope? = null

    /** An activity that began at or before this has been offered, or was a workout. IO dispatcher. */
    @Volatile
    private var ignoreBefore = 0L

    /** The workout this monitor started by itself, until it ends or is found stopped. IO dispatcher. */
    @Volatile
    private var autoStarted: Started? = null

    /**
     * Where the workout this monitor last ended by itself stopped, until the next look with no workout running: the
     * minutes after it may be the next activity, though a workout ran over them. IO dispatcher.
     */
    @Volatile
    private var resumeFrom: Long? = null

    private val workouts = WorkoutStore(MetricStoreWorkoutRows(store))

    /**
     * The last activity offered or started was a run, and no workout has run since: the run [ActivityDetector.detectRun]
     * finds after a slower stretch of it (a hill, a walk break) is that run, not a new one. IO dispatcher.
     */
    @Volatile
    private var offeredRun = false

    /** When [due] last let a look through. IO dispatcher. */
    @Volatile
    private var lastLook = 0L

    private data class Started(val sport: WorkoutSport, val at: Long)

    /** Looks from now on, at each write of steps. Main thread. */
    fun start() {
        if (scope != null) return
        ignoreBefore = clock()
        val looking = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = looking
        // The count's present value is no write; each one after it is. A ride writes no steps, so
        // the heart rate also wakes the look, but only with zones to measure a ride by.
        val writes = merge(
            store.updates(WearMetrics.STEPS).drop(1),
            // A minute of the wrist's movement is written as the vendor's collector wakes the watch anyway.
            store.updates(WearMetrics.MOVEMENT).drop(1),
            store.updates(WearMetrics.HEART_RATE).drop(1).filter { heartRateWakes() },
        )
        looking.launch {
            writes.collect { if (due()) check() }
        }
    }

    /**
     * Whether a write comes a [CHECK_MILLIS] after the last look, by the wall clock. A coroutine's `delay` counts
     * only the time the CPU is awake: in Doze, with the heart rate delivered in batches, its minute ran for many
     * real ones and a ride was over before the next look. IO dispatcher.
     */
    internal fun due(): Boolean {
        val now = clock()
        if (now - lastLook < CHECK_MILLIS && now >= lastLook) return false
        lastLook = now
        return true
    }

    fun stop() {
        scope?.cancel()
        scope = null
    }

    /**
     * Whether a heart rate write wakes [check]: with zones to measure a ride by, and while a workout
     * this monitor started runs. A wearer who stops writes no step minute, so without the second an
     * automatic workout would wait for the next walk to be ended; the workout keeps the heart rate
     * live, a reading a second, so the look comes once a minute ([CHECK_MILLIS]).
     */
    internal fun heartRateWakes(): Boolean =
        autoStarted != null || (settings().autoDetect && settings().zoneBasis() != null)

    /** One look at the step minutes; offers what it finds. Reads the store. */
    internal fun check() {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (workoutRunning()) notifications?.cancel(NOTIFICATION_ID)
        endAutoStarted()
        val found = look() ?: return
        debug.event("Workout", "detected", "sport" to found.sport.id, "minutes" to found.minutes)
        // A swim is only offered: the wearer turns the watch's water lock on before getting in, and strokes alone are thin proof.
        if (settings().autoStartWorkout && found.sport != WorkoutSport.SWIMMING_POOL) {
            autoStarted = Started(found.sport, clock())
            debug.event("Workout", "autoStart", "sport" to found.sport.id)
            WearAppService.startWorkout(context, found.sport, gps = false, startMillis = found.startMillis)
            // A pattern of its own, so it is felt as the watch starting a workout and not as a message.
            Haptics.play(context, HapticCue.AUTO_START)
            return
        }
        // Without the notification grant nothing can be offered; the activity counts as offered all the same.
        if (notifications == null || !notifications.areNotificationsEnabled()) return
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.detected_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
        )
        notifications.notify(NOTIFICATION_ID, offer(found))
    }

    /** Ends the workout this monitor started once the wearer has stopped ([ActivityDetector.ended]); forgets it once it is over. */
    private fun endAutoStarted() {
        val started = autoStarted ?: return
        val now = clock()
        if (!workoutRunning()) {
            autoStarted = null
            return
        }
        // A workout the wearer began after the automatic one ended is theirs to end.
        if (runningStartMillis()?.let { it > started.at } == true) {
            autoStarted = null
            return
        }
        if (now - started.at < ActivityDetector.END_MINUTES * 60_000L) return
        val steps = store.since(WearMetrics.STEPS, now - LOOKBACK_MILLIS, LOOKBACK_ROWS)
        val begun = runningStartMillis() ?: started.at
        // A run after a ride or a walk: the old one ends where the new one began, which the next look then finds.
        val next = ActivityDetector.takeover(started.sport, steps, now, store.since(WearMetrics.MOVEMENT, now - LOOKBACK_MILLIS, LOOKBACK_ROWS))
        if (next != null && next.startMillis > begun) {
            debug.event("Workout", "autoHandover", "from" to started.sport.id, "to" to next.sport.id)
            stopAutoStarted(next.startMillis)
            return
        }
        val riding = settings().zoneBasis()?.boundsBpm?.getOrNull(LIGHT_ZONE)
        val heartRate = if (started.sport == WorkoutSport.BIKING) {
            store.since(WearMetrics.HEART_RATE, now - ActivityDetector.END_MINUTES * 2 * 60_000L, RIDE_END_ROWS)
        } else {
            emptyList()
        }
        val movement = store.since(WearMetrics.MOVEMENT, now - ActivityDetector.END_MINUTES * 2 * 60_000L, LOOKBACK_ROWS)
        if (!ActivityDetector.ended(started.sport, steps, heartRate, now, riding, movement)) return
        debug.event("Workout", "autoStop", "sport" to started.sport.id)
        // Cut to where the wearer stopped: the idle minutes that told of the end are not the workout's.
        stopAutoStarted(ActivityDetector.stoppedAt(now))
    }

    private fun stopAutoStarted(endMillis: Long) {
        autoStarted = null
        resumeFrom = endMillis
        // Stored: what follows a workout this monitor ended itself needs no wait, after a restart of the process too.
        store.setState(OWN_END_KEY, endMillis.toString())
        WearAppService.stopWorkout(context, endMillis = endMillis)
    }

    /**
     * The walk or run to offer now, if there is one not offered yet: none while a workout runs,
     * whose minutes are then no walk to offer later either, and none with the setting off. Reads the store.
     */
    internal fun look(): ActivityDetector.Detection? {
        val now = clock()
        if (workoutRunning()) {
            // The stop this monitor sent is still on its way, unless the wearer has started one of their own since.
            if (runningStartMillis()?.let { start -> resumeFrom?.let { start >= it } } == true) resumeFrom = null
            if (resumeFrom == null) ignoreBefore = now
            offeredRun = false
            return null
        }
        resumeFrom?.let { ignoreBefore = it - 1 }
        resumeFrom = null
        if (!settings().autoDetect) return null
        // Changing and the way off right after a workout are no activity of their own, nor is one reaching back into it.
        workoutEnded(now)?.let { ignoreBefore = maxOf(ignoreBefore, it + ActivityDetector.AFTER_WORKOUT_MINUTES * 60_000L) }
        val rows = store.since(WearMetrics.STEPS, now - LOOKBACK_MILLIS, LOOKBACK_ROWS)
        val movement = store.since(WearMetrics.MOVEMENT, now - LOOKBACK_MILLIS, LOOKBACK_ROWS)
        // The run at the end of a walk already offered or recorded is new: the walk's start alone would refuse it. The one
        // at the end of a run already offered is that run: offered again, it would replace the first offer and its start.
        val found = sequenceOf(
            { ActivityDetector.detectSwim(movement, now) },
            { ActivityDetector.detect(rows, now, movement) },
            { detectRide(rows, movement, now) },
            { if (offeredRun) null else ActivityDetector.detectRun(rows, now, movement) },
        ).mapNotNull { it() }.firstOrNull { it.startMillis > ignoreBefore } ?: return null
        ignoreBefore = now
        offeredRun = found.sport == WorkoutSport.RUNNING
        return found
    }

    /** When the newest saved workout ended, null for none in a day or one this monitor ended itself. */
    private fun workoutEnded(now: Long): Long? {
        val end = workouts.latestEnd(now - DAY_MILLIS, DAY_WORKOUTS) ?: return null
        val own = store.state(OWN_END_KEY)?.toLongOrNull()
        return end.takeIf { own == null || abs(it - own) >= 60_000L }
    }

    /** A ride, only with a maximum heart rate from the phone: without it there are no zones to measure the effort by. */
    private fun detectRide(steps: List<WearLinkProtocol.StepMinute>, movement: List<MovementMinute>, now: Long): ActivityDetector.Detection? {
        val riding = settings().zoneBasis()?.boundsBpm?.getOrNull(LIGHT_ZONE) ?: return null
        // From the last offer or workout on (a ride that began before it is refused anyway, with two minutes' slack
        // for a detection's own minute), at most as far back as a workout may begin.
        val from = maxOf(ignoreBefore - 2 * 60_000L, now - LOOKBACK_MILLIS)
        val heartRate = store.since(WearMetrics.HEART_RATE, from, RIDE_LOOKBACK_ROWS)
        return ActivityDetector.detectRide(steps, heartRate, now, riding, movement)
    }

    private fun offer(found: ActivityDetector.Detection): Notification {
        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            // A notification's activity intent starts a task of its own; no flag (WearRecents).
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val record = PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID,
            Intent(context, ActivityDetectionReceiver::class.java)
                .setAction(ACTION_RECORD)
                .putExtra(EXTRA_SPORT, found.sport.id)
                .putExtra(EXTRA_START, found.startMillis),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        // A ride is told by its heart rate; its steps are few by what it is.
        val text = if (found.sport == WorkoutSport.SWIMMING_POOL) context.getString(R.string.detected_swim_body, found.minutes) else found.heartRateBpm?.let { context.getString(R.string.detected_ride_body, found.minutes, it) } ?: context.getString(
            R.string.detected_body,
            found.minutes,
            context.resources.getQuantityString(R.plurals.detected_steps, found.steps, found.steps),
        )
        val title = when (found.sport) {
            WorkoutSport.RUNNING -> R.string.detected_run
            WorkoutSport.BIKING -> R.string.detected_ride
            WorkoutSport.SWIMMING_POOL -> R.string.detected_swim
            else -> R.string.detected_walk
        }
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle(context.getString(title))
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_launcher_monochrome),
                    context.getString(R.string.detected_start),
                    record,
                ).build(),
            )
            .build()
    }

    companion object {
        const val ACTION_RECORD = "tech.mmarca.openwatch.wear.RECORD_DETECTED"
        const val EXTRA_SPORT = "sport"
        const val EXTRA_START = "start"
        const val CHANNEL_ID = "detected_activity"

        const val OWN_END_KEY = "detection_own_end"
        private const val DAY_MILLIS = 24 * 60 * 60_000L
        private const val DAY_WORKOUTS = 100

        // 1 is the link's, 2 WearPhoneRequests', 3 the workout's, 4 SyncReminder's.
        const val NOTIFICATION_ID = 5

        /** At most one look a minute: the detector works in whole minutes. */
        private const val CHECK_MILLIS = 60_000L

        /** As far back as a workout may begin (`WorkoutRecorder`), and the rows that cover it. */
        private const val LOOKBACK_MILLIS = 3 * 60 * 60_000L
        private const val LOOKBACK_ROWS = 200

        /**
         * The heart rate rows of the look-back window, oldest first, so the limit must not cut the newest: three hours
         * at a sample every ten seconds are 1,080 rows, and a workout's one a second lies before `ignoreBefore`.
         */
        private const val RIDE_LOOKBACK_ROWS = 4_000

        /** The heart rate rows of the last ten minutes: a workout stores one a second. */
        private const val RIDE_END_ROWS = 700

        /** Zone 2, from index 0: its lower bound is the ACSM's light intensity, an easy ride's. */
        private const val LIGHT_ZONE = 1
    }
}

/** The offer's Record action: the workout starts at the detected start, without a route, as the wearer walked so far without one. */
class ActivityDetectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ActivityDetectionMonitor.ACTION_RECORD) return
        val sport = WorkoutSport.fromId(intent.getStringExtra(ActivityDetectionMonitor.EXTRA_SPORT)) ?: return
        val start = intent.getLongExtra(ActivityDetectionMonitor.EXTRA_START, 0L).takeIf { it > 0L } ?: return
        context.getSystemService(NotificationManager::class.java)?.cancel(ActivityDetectionMonitor.NOTIFICATION_ID)
        WearAppService.startWorkout(context, sport, gps = false, startMillis = start)
    }
}
