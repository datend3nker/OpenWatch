package tech.mmarca.openwatch.wear.features.recording

import androidx.annotation.StringRes

/** A workout as the workout screens draw it, running or finished. A null value means "no reading yet". */
data class RecordingUiState(
    val activityType: ActivityType = ActivityType.WALK,
    /** The sport's own name, when it is more precise than [activityType]'s. */
    @param:StringRes val title: Int? = null,
    val elapsedSeconds: Long = 0,
    val heartRateBpm: Int? = null,
    val distanceMeters: Int? = null,
    val steps: Int? = null,
    val elevationGainMeters: Int? = null,
    /** The speed now, for the running workout; null while paused or without a recent fix, which reads as a dash. */
    val speedMetersPerSecond: Double? = null,
    /** Distance over active time, for the summary. */
    val averageSpeedMetersPerSecond: Double? = null,
    /** The highest speed any fix gave: at least that, since a peak between two fixes is not seen. */
    val maxSpeedMetersPerSecond: Double? = null,
    /** Metres descended by the barometer. */
    val descentMeters: Int? = null,
    val averageHeartRateBpm: Int? = null,
    val paused: Boolean = false,
    /** A route sport without a usable GPS fix yet. */
    val waitingForFix: Boolean = false,
    /** The workout records in the GPS saving mode: a small mark on the live screen, a line in the summary. */
    val gpsSaver: Boolean = false,
    /** A sport with a route recorded without location: the summary says so once. */
    val gpsOff: Boolean = false,
    /** Location is switched off on the watch: no fix will come until it is on. */
    val locationOff: Boolean = false,
    /** True while the battery is at the level the workout warns of. */
    val lowBattery: Boolean = false,
    /** How far the workout's goal is, in percent, up to 100; null for a workout with no goal that measures progress. */
    val goalPercent: Int? = null,
    /** Seconds ahead of (positive) or behind a pace goal's plan; null for any other goal. */
    val aheadSeconds: Int? = null,
    /** Where an interval workout is: hard or easy, the round and the seconds left in it. */
    val phase: tech.mmarca.openwatch.wear.workout.WorkoutGoal.Interval.Phase? = null,
    /** Where a plan's workout is: the step and what is left of it. */
    val step: tech.mmarca.openwatch.wear.workout.StepsTracker.Position? = null,
    /** What the goal page shows; null for a workout with no goal or plan, which has no such page. */
    val goalStage: tech.mmarca.openwatch.wear.workout.GoalStageView? = null,
    /** The lap markers a workout without a plan has taken, so a new one can be flashed. */
    val laps: Int = 0,
)
