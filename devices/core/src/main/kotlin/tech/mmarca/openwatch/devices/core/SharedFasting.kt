package tech.mmarca.openwatch.devices.core

import kotlinx.coroutines.flow.Flow

/** One fast of the shared plan, in epoch milliseconds. */
data class SharedFastingWindow(val startMillis: Long, val endMillis: Long)

/**
 * The fasting plan an app connected over OpenLink shares (version 11, capability `fasting`), in
 * plain values so a device family needs no OpenLink type. All empty means the timer is off.
 */
data class SharedFastingPlan(
    val windows: List<SharedFastingWindow> = emptyList(),
    val label: String = "",
    val mealReminderMillis: List<Long> = emptyList(),
    val drinkReminderMillis: List<Long> = emptyList(),
    /** The app had applied every watch action up to this time when it sent the plan; 0 for none. */
    val absorbedThroughMillis: Long = 0,
)

enum class SharedFastingAction {
    START,
    BREAK,
    STOP,
}

/** What the wearer did with a watch's fasting timer; [id] is the watch's, chosen once. */
data class SharedFastingEvent(val id: String, val action: SharedFastingAction, val atMillis: Long)

/** The fasting timer between the connected app and the watches: the app plans, a watch shows and collects. */
interface SharedFasting {

    /** The plan a watch should show, empty for none; null while no app has ever shared one. */
    fun plan(): SharedFastingPlan?

    /** [plan] as it changes: a new plan, a permission taken away. */
    val changes: Flow<SharedFastingPlan?>

    /**
     * Keeps what a watch reports until the app has taken it. Returns the ids the watch may forget:
     * all of them once stored, none if storing failed.
     */
    fun take(events: List<SharedFastingEvent>): List<String>
}
