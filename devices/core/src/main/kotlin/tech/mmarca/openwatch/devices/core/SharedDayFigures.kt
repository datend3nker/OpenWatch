package tech.mmarca.openwatch.devices.core

/**
 * The figures per day the apps connected over OpenLink share (version 12, capability
 * `day-figures`), which the watch shows instead of its own. Read from memory.
 */
interface SharedDayFigures {

    /** The cardio load by local date (epoch day), the first app by package name per date; empty when no app shares any. */
    fun cardioLoads(): Map<Long, Int>
}
