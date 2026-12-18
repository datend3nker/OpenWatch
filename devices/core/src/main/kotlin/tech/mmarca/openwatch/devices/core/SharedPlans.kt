package tech.mmarca.openwatch.devices.core

/** A workout plan an app connected over OpenLink shares: the name its owner chose and the goal id of a plan of steps. */
data class SharedPlan(val name: String, val goal: String, val exerciseType: Int = ANY_EXERCISE_TYPE) {
    companion object {
        /** A plan for every workout type. */
        const val ANY_EXERCISE_TYPE: Int = -1
    }
}

/**
 * The workout plans the apps connected over OpenLink share, in plain values, so a device family
 * needs no OpenLink type: the link host keeps them and implements this. Read from memory.
 */
interface SharedPlans {

    /** The plans of every app that may still share them, at most eight, a name once. */
    fun current(): List<SharedPlan>
}
