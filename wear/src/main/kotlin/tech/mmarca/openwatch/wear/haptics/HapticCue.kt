package tech.mmarca.openwatch.wear.haptics

/** How the watch buzzes. Pure data, so the choice can be tested off the watch. */
enum class HapticCue(
    /** Alternating off and on times in milliseconds; it starts with an off time. */
    val timings: LongArray,
) {
    /** One short pulse: a result is in, a workout was saved, or it paused by itself. */
    PULSE(longArrayOf(0, 80)),

    /** Two short pulses: a measurement failed, or a workout went on by itself. */
    DOUBLE_PULSE(longArrayOf(0, 80, 120, 80)),

    /**
     * A workout began by itself: three pulses that grow, then a pause the notifications' single buzz never has,
     * so it is felt as the watch starting and not as a message.
     */
    AUTO_START(longArrayOf(0, 40, 90, 80, 90, 160)),

    /** A goal is reached: a long pulse, a short one, a long one. */
    GOAL_REACHED(longArrayOf(0, 250, 120, 80, 120, 250)),

    /** An interval's hard part begins: two sharp pulses. */
    INTERVAL_WORK(longArrayOf(0, 120, 80, 120)),

    /** An interval's easy part begins: one long, soft pulse. */
    INTERVAL_REST(longArrayOf(0, 500)),

    /** The heart rate left its zone upwards: ease off. Three quick pulses. */
    ZONE_HIGH(longArrayOf(0, 60, 80, 60, 80, 60)),

    /** The heart rate fell below its zone: one long, low pulse. */
    ZONE_LOW(longArrayOf(0, 400)),

    /** Time to get up after sitting: two firm pulses and a long one, felt as a nudge and not as a message. */
    MOVE_REMINDER(longArrayOf(0, 200, 150, 200, 150, 450)),

    /** The battery is at 15 percent during a workout: four short pulses, once. */
    LOW_BATTERY(longArrayOf(0, 100, 100, 100, 100, 100, 100, 100)),
    /** A question in the morning, not an alert: one soft, short pulse. */
    CHECK_IN(longArrayOf(0, 60)),

    /** A tick while a button is held and a ring fills: the hold is on its way. */
    TICK(longArrayOf(0, 15)),

    /** One long pulse: a held button's hold is complete (the workout ends). */
    HOLD_COMPLETE(longArrayOf(0, 220)),
}

/** The cue for the end of a workout: a pulse when it was saved, nothing for a slip that was dropped. */
fun hapticCueForWorkoutEnd(saved: Boolean): HapticCue? = if (saved) HapticCue.PULSE else null
