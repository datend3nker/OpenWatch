package tech.mmarca.openwatch.wear.features.recording

/** A live value a workout can report. Which ones a workout has depends on the watch. */
enum class WorkoutField {
    HEART_RATE,
    DISTANCE,
    PACE,
    SPEED,
    ELEVATION,
    STEPS,

    /** The highest speed any fix gave; a lower bound with sparse fixes (`GpsSaver`). */
    MAX_SPEED,

    /** Metres descended by the barometer. */
    DESCENT,
}
