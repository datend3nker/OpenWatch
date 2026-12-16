package tech.mmarca.openwatch.wearlink

import java.util.Base64

/**
 * The workout plans the phone gives the watch to run alone: a name and a plan of steps, the goal
 * id of [WearLinkWorkoutControl] (`steps:d2000:d3000p240-299:d2000`).
 *
 * `PLAN_PUT <slot> <goal> <name>` → `PLAN_OK`: the plan in [slot] (0 to [MAX_PLANS] - 1), its name
 * in base64url without padding; and `PLAN_KEEP <count>` → `PLAN_OK`: the plans from slot [count]
 * on are removed, so a list the phone shortened or emptied is the watch's list too. The phone
 * sends every slot, then the keep. `ERROR bad_request` for a line the watch does not take.
 *
 * Only a watch that announces [WearLinkProtocol.CAP_PLANS] is sent them; added without a version
 * bump. A name is at most [MAX_NAME_CHARS] characters, so a line fits
 * [WearLinkProtocol.MAX_LINE_LENGTH] with a plan of 20 steps.
 */
object WearLinkPlans {
    const val PUT: String = "PLAN_PUT"
    const val KEEP: String = "PLAN_KEEP"
    const val OK: String = "PLAN_OK"

    const val MAX_PLANS: Int = 8
    const val MAX_NAME_CHARS: Int = 24

    data class Plan(val name: String, val goal: String) {
        /** A trimmed single line of 1 to [MAX_NAME_CHARS] characters, and a plan of steps. */
        val isValid: Boolean
            get() = name == name.trim() && name.length in 1..MAX_NAME_CHARS && name.none { it.isISOControl() } &&
                WearLinkWorkoutControl.isStepsGoal(goal) && WearLinkWorkoutControl.isGoal(goal)
    }

    sealed class Line {
        data class Put(val slot: Int, val plan: Plan) : Line()
        data class Keep(val count: Int) : Line()
    }

    fun formatPut(slot: Int, plan: Plan): String =
        "$PUT $slot ${plan.goal} " + Base64.getUrlEncoder().withoutPadding().encodeToString(plan.name.toByteArray(Charsets.UTF_8))

    fun formatKeep(count: Int): String = "$KEEP $count"

    /** Null unless [line] is a well-formed `PLAN_PUT` or `PLAN_KEEP`. */
    fun parse(line: String): Line? {
        val fields = line.trim().split(' ').filter { it.isNotEmpty() }
        return when (fields.firstOrNull()) {
            PUT -> parsePut(fields)
            KEEP -> fields.getOrNull(1)?.toIntOrNull()?.takeIf { fields.size == 2 && it in 0..MAX_PLANS }?.let(Line::Keep)
            else -> null
        }
    }

    private fun parsePut(fields: List<String>): Line.Put? {
        if (fields.size != 4) return null
        val slot = fields[1].toIntOrNull()?.takeIf { it in 0 until MAX_PLANS } ?: return null
        val name = runCatching { String(Base64.getUrlDecoder().decode(fields[3]), Charsets.UTF_8) }.getOrNull() ?: return null
        val plan = Plan(name, fields[2]).takeIf { it.isValid } ?: return null
        return Line.Put(slot, plan)
    }
}
