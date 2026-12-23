package tech.mmarca.openwatch.devices.core

/**
 * One night as the app connected over OpenLink resolved it (its source choice, merging and window),
 * in plain values so a device family needs no OpenLink type. [epochDay] is the local date of waking
 * up; a null figure is "not known", never zero. The bed times are minutes of the local day.
 */
data class SharedSleepNight(
    val epochDay: Long,
    val asleepMinutes: Int? = null,
    val awakeMinutes: Int? = null,
    val remMinutes: Int? = null,
    val lightMinutes: Int? = null,
    val deepMinutes: Int? = null,
    val inBedMinutes: Int? = null,
    val bedStartMinute: Int? = null,
    val bedEndMinute: Int? = null,
)

/**
 * The nights the apps connected over OpenLink share (version 10, capability `sleep`), which the
 * watch shows instead of the night picked from Health Connect. Read from memory.
 */
interface SharedSleepNights {

    /** The shared nights by local date of waking up, the first app by package name per date; empty when no app shares any. */
    fun current(): Map<Long, SharedSleepNight>
}
