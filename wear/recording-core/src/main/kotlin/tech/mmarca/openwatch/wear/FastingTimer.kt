package tech.mmarca.openwatch.wear

import tech.mmarca.openwatch.wearlink.WearLinkFasting

/** One thing the wearer did with the timer, and whether a phone has stored it. */
data class FastingAction(val event: WearLinkFasting.Event, val sent: Boolean = false)

/** What the watch keeps of the fasting timer. The plan is the phone's; the actions are the wearer's. */
data class FastingState(
    val plan: WearLinkFasting.Plan = WearLinkFasting.Plan(),
    val actions: List<FastingAction> = emptyList(),
    /** How long a fast started on the watch runs: that of the plan's own fasts; 0 while there was none. */
    val lengthMillis: Long = 0,
) {
    /** The actions no phone has stored yet. */
    val unsent: List<WearLinkFasting.Event> get() = actions.filterNot { it.sent }.map { it.event }
}

/** What the fasting screen shows at one moment. */
sealed class FastingView {
    /** No plan ever, or the phone app turned the timer off. */
    data object NoPlan : FastingView()

    /** The wearer turned the timer off; [canStart] a fast anyway. */
    data class Stopped(val canStart: Boolean) : FastingView()

    data class Fasting(val window: WearLinkFasting.Window) : FastingView()

    /** Between fasts, or before or after the plan's. [since] is when the last fast ended, [nextStart] when the next begins. */
    data class Eating(val since: Long?, val nextStart: Long?, val canStart: Boolean) : FastingView()
}

/**
 * The rules of the fasting timer. The watch computes nothing about health: it shows the phone's
 * plan with the wearer's own actions laid over it, the ones the plan's author did not know of yet
 * ([WearLinkFasting.Plan.absorbedMillis]). So the watch runs on without the phone, and a plan made
 * before an action cannot undo it.
 */
object FastingTimer {

    private const val KEEP_MILLIS = 4L * 24 * 60 * 60 * 1000

    private data class Effective(val windows: List<WearLinkFasting.Window>, val stopped: Boolean, val silenced: Boolean)

    private fun effective(state: FastingState): Effective {
        var windows = state.plan.windows
        var stopped = false
        var silenced = false
        // Every action still kept applies: [withPlan] drops those a plan has taken in, and a phone's
        // receipt alone, which comes before its next plan, changes nothing.
        state.actions.map { it.event }
            .sortedBy { it.atMillis }
            .forEach { event ->
                val at = event.atMillis
                when (event.action) {
                    WearLinkFasting.Action.STOP -> {
                        windows = emptyList()
                        stopped = true
                        silenced = true
                    }
                    WearLinkFasting.Action.START -> {
                        stopped = false
                        // Over a plan that did not know of it, the fast the wearer started is the one that runs.
                        if (state.lengthMillis > 0) {
                            val own = WearLinkFasting.Window(at, at + state.lengthMillis)
                            windows = windows.filterNot { it.startMillis < own.endMillis && it.endMillis > own.startMillis } + own
                        }
                    }
                    WearLinkFasting.Action.BREAK -> windows = windows.mapNotNull {
                        if (at >= it.startMillis && at < it.endMillis) it.copy(endMillis = at).takeIf { cut -> cut.endMillis > cut.startMillis } else it
                    }
                }
            }
        return Effective(windows.sortedBy { it.startMillis }, stopped, silenced)
    }

    fun view(state: FastingState, now: Long): FastingView {
        val effective = effective(state)
        val running = effective.windows.firstOrNull { now >= it.startMillis && now < it.endMillis }
        if (running != null) return FastingView.Fasting(running)
        val canStart = state.lengthMillis > 0
        if (effective.stopped) return FastingView.Stopped(canStart)
        val next = effective.windows.firstOrNull { it.startMillis > now }?.startMillis
        val since = effective.windows.filter { it.endMillis <= now }.maxOfOrNull { it.endMillis }
        if (next == null && since == null && !canStart && state.plan.isEmpty) return FastingView.NoPlan
        return FastingView.Eating(since, next, canStart)
    }

    /** Whether a fast runs, a next one is planned or a reminder is still to come, which only the timer can turn off. */
    fun planned(state: FastingState, now: Long): Boolean = when (val view = view(state, now)) {
        is FastingView.Fasting -> true
        is FastingView.Eating -> view.nextStart != null || reminders(state, now).isNotEmpty()
        is FastingView.Stopped, FastingView.NoPlan -> false
    }

    /** The phone's [plan] replaces the one before; the wearer's actions stay until a plan has taken them in. */
    fun withPlan(state: FastingState, plan: WearLinkFasting.Plan, now: Long): FastingState {
        val valid = plan.valid()
        val actions = state.actions.filterNot { (event, sent) ->
            sent && (event.atMillis <= valid.absorbedMillis || (event.action != WearLinkFasting.Action.STOP && now - event.atMillis > KEEP_MILLIS))
        }
        val length = (valid.windows.firstOrNull { it.endMillis > now } ?: valid.windows.lastOrNull())?.lengthMillis
        val wearerStopped = actions.any { it.event.action == WearLinkFasting.Action.STOP }
        return FastingState(
            valid,
            actions,
            // An empty plan the wearer did not cause turns the timer off altogether.
            length ?: if (valid.isEmpty && !wearerStopped) 0 else state.lengthMillis,
        )
    }

    /** [state] after the wearer did [action] at [now], or null where it makes no sense then (a second tap) or no room is left. */
    fun act(state: FastingState, action: WearLinkFasting.Action, id: String, now: Long): FastingState? {
        val view = view(state, now)
        val possible = when (action) {
            WearLinkFasting.Action.START -> (view as? FastingView.Eating)?.canStart == true || (view as? FastingView.Stopped)?.canStart == true
            WearLinkFasting.Action.BREAK -> view is FastingView.Fasting
            WearLinkFasting.Action.STOP -> view is FastingView.Fasting || view is FastingView.Eating
        }
        if (!possible) return null
        // Room is made of what a phone already has; an action no phone has yet is never given up.
        var actions = state.actions
        while (actions.size >= WearLinkFasting.MAX_EVENTS) {
            val oldest = actions.firstOrNull { it.sent } ?: return null
            actions = actions - oldest
        }
        return state.copy(actions = actions + FastingAction(WearLinkFasting.Event(id, action, now)))
    }

    /** The phone has stored the events [ids]. */
    fun sent(state: FastingState, ids: Collection<String>): FastingState =
        state.copy(actions = state.actions.map { if (it.event.id in ids) it.copy(sent = true) else it })

    enum class Reminder { MEAL, DRINK }

    /** The plan's reminders after [after], in time order; none while the wearer has the timer off. */
    fun reminders(state: FastingState, after: Long): List<Pair<Long, Reminder>> {
        if (effective(state).silenced) return emptyList()
        val meals = state.plan.mealMillis.filter { it > after }.map { it to Reminder.MEAL }
        val drinks = state.plan.drinkMillis.filter { it > after }.map { it to Reminder.DRINK }
        return (meals + drinks).sortedBy { it.first }
    }

    /** The state as text for the watch's preferences: the plan's lines, the length, then an action a line. */
    fun encode(state: FastingState): String = buildList {
        WearLinkFasting.planParts(state.plan).forEach { add(WearLinkFasting.format(it)) }
        add("$LENGTH ${state.lengthMillis}")
        state.actions.forEach { add("${WearLinkFasting.formatEvent(it.event)} ${if (it.sent) 1 else 0}") }
    }.joinToString("\n")

    fun decode(text: String): FastingState {
        val assembler = WearLinkFasting.PlanAssembler()
        var state = FastingState()
        for (line in text.lines()) {
            val part = WearLinkFasting.parse(line) as? WearLinkFasting.Request.PlanPart
            if (part != null) {
                val step = assembler.add(part)
                if (step is WearLinkFasting.PlanAssembler.Step.Done) state = state.copy(plan = step.plan)
                continue
            }
            val event = WearLinkFasting.parseEvent(line)
            if (event != null) {
                state = state.copy(actions = state.actions + FastingAction(event, sent = line.endsWith(" 1")))
            } else if (line.startsWith("$LENGTH ")) {
                state = state.copy(lengthMillis = line.substringAfter(' ').toLongOrNull() ?: 0)
            }
        }
        return state
    }

    private const val LENGTH = "LEN"
}
