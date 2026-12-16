package tech.mmarca.openwatch.wear.workout

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import tech.mmarca.openwatch.wearlink.WearLinkPlans

/**
 * The workout plans the phone gave the watch ([WearLinkPlans]): up to [WearLinkPlans.MAX_PLANS], each a name and a
 * plan of steps, kept in the slot the phone sent it to. They are on the watch, so a wearer without the phone near
 * starts one from the goal screen. A line the phone sent is checked again here: the goal must be a plan of
 * steps [WorkoutGoal] reads.
 */
internal class WorkoutPlans(private val prefs: SharedPreferences) {

    /** The plans in slot order. */
    fun all(): List<Plan> = (0 until WearLinkPlans.MAX_PLANS).mapNotNull { slot ->
        val text = prefs.getString(slotKey(slot), null) ?: return@mapNotNull null
        val goal = text.substringAfter('\t', "")
        val steps = WorkoutGoal.fromId(goal) as? WorkoutGoal.Steps ?: return@mapNotNull null
        Plan(text.substringBefore('\t'), steps)
    }

    /** Keeps one line of the phone's list; false for a plan this watch cannot read. */
    fun apply(line: WearLinkPlans.Line): Boolean = when (line) {
        is WearLinkPlans.Line.Put -> {
            val readable = WorkoutGoal.fromId(line.plan.goal) is WorkoutGoal.Steps
            if (readable) prefs.edit { putString(slotKey(line.slot), "${line.plan.name}\t${line.plan.goal}") }
            readable
        }
        is WearLinkPlans.Line.Keep -> {
            prefs.edit { for (slot in line.count until WearLinkPlans.MAX_PLANS) remove(slotKey(slot)) }
            true
        }
    }

    class Plan(val name: String, val goal: WorkoutGoal.Steps)

    private fun slotKey(slot: Int) = "slot_$slot"

    companion object {
        private const val FILE = "workout_plans"

        fun of(context: Context) = WorkoutPlans(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    }
}
