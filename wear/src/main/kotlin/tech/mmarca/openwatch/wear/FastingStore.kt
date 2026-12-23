package tech.mmarca.openwatch.wear

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.openwatch.wearlink.WearLinkFasting
import tech.mmarca.openwatch.wearlink.WearLinkProtocol

/**
 * Where the watch keeps the fasting timer ([FastingState]; its rules are [FastingTimer]'s): the
 * phone's plan, so the timer runs on without the phone, and the wearer's actions, until a phone has
 * them. Reads its file on the first use and writes on each change: off the main thread.
 */
internal class FastingStore(
    private val prefs: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** The plan or the wearer's part of it changed: the reminders may have too. */
    private val onChanged: () -> Unit = {},
) {
    private val held: MutableStateFlow<FastingState> by lazy {
        MutableStateFlow(prefs.getString(KEY_STATE, null)?.let(FastingTimer::decode) ?: FastingState())
    }

    val state: StateFlow<FastingState> get() = held

    /** A plan arrives in parts; each phone's on its own. */
    private val assemblers = HashMap<String, WearLinkFasting.PlanAssembler>()

    /** What the wearer tapped. False where it makes no sense any more. */
    fun act(action: WearLinkFasting.Action): Boolean {
        val changed = synchronized(this) {
            val next = FastingTimer.act(held.value, action, newId(), clock()) ?: return false
            save(next)
        }
        if (changed) onChanged()
        return changed
    }

    /** One request of the phone at [peerAddress] ([WearLinkFasting]); the reply lines, or null for one refused. Link thread. */
    fun request(peerAddress: String, request: WearLinkFasting.Request): List<String>? {
        var changed = false
        val reply = synchronized(this) {
            when (request) {
                is WearLinkFasting.Request.PlanPart ->
                    when (val step = assemblers.getOrPut(peerAddress) { WearLinkFasting.PlanAssembler() }.add(request)) {
                        WearLinkFasting.PlanAssembler.Step.Refused -> null
                        WearLinkFasting.PlanAssembler.Step.More -> listOf(WearLinkFasting.OK)
                        is WearLinkFasting.PlanAssembler.Step.Done -> {
                            val next = FastingTimer.withPlan(held.value, step.plan, clock())
                            changed = next != held.value
                            if (changed && !save(next)) null else listOf(WearLinkFasting.OK)
                        }
                    }
                WearLinkFasting.Request.Events -> held.value.unsent.map(WearLinkFasting::formatEvent) +
                    WearLinkProtocol.formatEnd(held.value.unsent.size, false)
                is WearLinkFasting.Request.Ack ->
                    if (save(FastingTimer.sent(held.value, request.ids))) listOf(WearLinkProtocol.formatEnd(0, false)) else null
            }
        }
        if (changed) onChanged()
        return reply
    }

    // Committed: a tap must survive the process, and the phone takes a plan as kept.
    private fun save(next: FastingState): Boolean {
        val saved = prefs.edit().putString(KEY_STATE, FastingTimer.encode(next)).commit()
        if (saved) held.value = next
        return saved
    }

    companion object {
        private const val FILE = "fasting"
        private const val KEY_STATE = "state"

        fun preferences(context: Context): SharedPreferences = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }
}
