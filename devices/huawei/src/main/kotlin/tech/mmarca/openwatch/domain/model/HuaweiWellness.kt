package tech.mmarca.openwatch.domain.model

import java.time.Instant

/**
 * What a band measures that Health Connect has no type for. The names are stored: do not
 * rename them.
 */
enum class HuaweiWellnessMetric(val storageName: String) {
    /** A stress reading, 1 to 99; its level (1 relaxed to 4 high) is [STRESS_LEVEL]. */
    STRESS("stress"),
    STRESS_LEVEL("stress_level"),

    /** A night's sleep score, 0 to 100. */
    SLEEP_SCORE("sleep_score"),

    /** The share of the night in bed spent asleep, percent. */
    SLEEP_EFFICIENCY("sleep_efficiency"),

    /** Minutes from going to bed to falling asleep. */
    SLEEP_LATENCY("sleep_latency"),

    /** Times the wearer woke in the night. */
    SLEEP_WAKE_COUNT("sleep_wake_count"),

    /** How often breathing faltered in the night, an hour (the respiratory disturbance index). */
    SLEEP_BREATHING_DISTURBANCES("sleep_breathing_disturbances"),

    /** The band's reading of the wearer's mood: its state (1 unpleasant, 2 calm, 3 pleasant, as the band words it). */
    EMOTION("emotion"),

    /** How pleasant (valence) and how stirred (arousal) the mood read, the band's own scales. */
    EMOTION_VALENCE("emotion_valence"),
    EMOTION_AROUSAL("emotion_arousal"),

    /** A night's sleep apnea risk, 1 (low) to 4 (high). */
    SLEEP_APNEA("sleep_apnea"),

    /** The altitude the band's barometer read, outside a workout: centimetres above sea level. */
    ALTITUDE("altitude"),

    /**
     * The band's check of the pulse's rhythm from its light sensor: 1 nothing irregular, 2 premature
     * beats suspected, 3 atrial fibrillation suspected, 4 a risk of atrial fibrillation, 5 a risk of
     * premature beats. The band's own reading, not a diagnosis; the codes as one other port read them.
     */
    ARRHYTHMIA("arrhythmia"),
    ;

    companion object {
        fun of(storageName: String): HuaweiWellnessMetric? = entries.firstOrNull { it.storageName == storageName }
    }
}

/** One reading of [metric], over [start] to [end] (the same instant for one that is not a span). */
data class HuaweiWellnessSample(val metric: HuaweiWellnessMetric, val start: Instant, val end: Instant, val value: Long)
