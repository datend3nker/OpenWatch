package tech.mmarca.openwatch.link

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import tech.mmarca.openlink.OpenLink
import tech.mmarca.openlink.OpenLinkFastingAction
import tech.mmarca.openlink.OpenLinkFastingEvent
import tech.mmarca.openlink.OpenLinkFastingPlan
import tech.mmarca.openlink.OpenLinkFastingWindow
import tech.mmarca.openlink.OpenLinkTrust
import tech.mmarca.openlink.host.OpenLinkClientRecord
import tech.mmarca.openlink.host.OpenLinkHost
import tech.mmarca.openlink.host.OpenLinkHostCore
import tech.mmarca.openwatch.devices.core.SharedFasting
import tech.mmarca.openwatch.devices.core.SharedFastingAction
import tech.mmarca.openwatch.devices.core.SharedFastingEvent
import tech.mmarca.openwatch.devices.core.SharedFastingPlan
import tech.mmarca.openwatch.devices.core.SharedFastingWindow

/**
 * The fasting timer's side of OpenLink (version 11, capability `fasting`): the one plan the last
 * caller shared, and the events the watches report until a client acknowledges them. Both are kept
 * across a restart. The plan goes with the permission. The ids of acknowledged events are kept too,
 * since a watch that missed the phone's answer sends an event again.
 */
@Singleton
class LinkFastingStore(
    private val prefs: SharedPreferences,
    private val clients: StateFlow<List<OpenLinkClientRecord>>,
    /** Hands an event to the host library, which tells the clients. */
    private val publish: (OpenLinkFastingEvent) -> Unit,
    private val restoreInHost: (List<OpenLinkFastingEvent>) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) : SharedFasting {

    @Inject
    constructor(@ApplicationContext context: Context, core: OpenLinkHostCore, host: Lazy<OpenLinkHost>) : this(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
        core.clients,
        { host.get().publishFastingEvent(it) },
        { host.get().restoreFastingEvents(it) },
    )

    /** [absorbed]: every action up to this time was known to the client that sent [plan] at [acceptedAt]. */
    private class Held(val owner: String, val plan: OpenLinkFastingPlan, val absorbed: Long, val acceptedAt: Long)

    /** Null until an app shared a plan. */
    private var held: Held? = readPlan()
    private val events: LinkedHashMap<String, OpenLinkFastingEvent> = readEvents()
    private val acknowledged: LinkedHashSet<String> = LinkedHashSet(prefs.getString(KEY_ACKNOWLEDGED, "").orEmpty().lines().filter { it.isNotEmpty() })
    /** Per app, the newest action it acknowledged: only that app is known to have applied it. */
    private val acknowledgedThrough = HashMap<String, Long>()
    private val revision = MutableStateFlow(0)

    override val changes: Flow<SharedFastingPlan?> = combine(revision, clients) { _, _ -> plan() }.distinctUntilChanged()

    /** Takes [owner]'s plan, which replaces the one before, whoever sent that; an empty one clears the timer. */
    @Synchronized
    fun accept(owner: String, plan: OpenLinkFastingPlan) {
        val previous = held
        // An action still waiting for a client was not known to this plan's author, nor is any after it.
        val unknownFrom = events.values.minOfOrNull { it.atMillis } ?: Long.MAX_VALUE
        held = Held(owner, plan.valid(), minOf(through(owner), unknownFrom - 1).coerceAtLeast(0), clock())
        if (!save()) {
            held = previous
            error("fasting plan not saved")
        }
    }

    @Synchronized
    override fun plan(): SharedFastingPlan? {
        val current = held ?: return null
        if (!current.plan.isEmpty && !allowed(current.owner)) {
            // Forgotten with the permission: a later grant shows only what is shared after it.
            held = Held(current.owner, OpenLinkFastingPlan.EMPTY, current.absorbed, current.acceptedAt)
            save()
        }
        return held?.let { it.plan.toShared(it.absorbed) }
    }

    override fun take(events: List<SharedFastingEvent>): List<String> {
        val fresh = store(events) ?: return emptyList()
        // Outside the lock: the host calls back into this store when it drops an old event.
        fresh.forEach(publish)
        return events.map { it.id }
    }

    /** The events that are new, stored; null if they could not be. */
    @Synchronized
    private fun store(reported: List<SharedFastingEvent>): List<OpenLinkFastingEvent>? {
        val fresh = reported.filter { it.id !in events && it.id !in acknowledged }
            .mapNotNull { OpenLinkFastingEvent(it.id, it.action.toLink(), it.atMillis).valid() }
        if (fresh.isEmpty()) return emptyList()
        val previous = held
        fresh.forEach { events[it.id] = it }
        held = previous?.after(fresh)
        if (save()) return fresh
        fresh.forEach { events.remove(it.id) }
        held = previous
        return null
    }

    /** The held plan once the watch's [reported] actions are in. */
    private fun Held.after(reported: List<OpenLinkFastingEvent>): Held {
        // The wearer turned the timer off: a plan from before must not start it again. One accepted since stays.
        val stopped = reported.any { it.action == OpenLinkFastingAction.STOP && it.atMillis >= acceptedAt }
        // An action that only now arrives from a watch was unknown to the plan's author, however old it is.
        val known = minOf(absorbed, reported.minOf { it.atMillis } - 1)
        return Held(owner, if (stopped) OpenLinkFastingPlan.EMPTY else plan, known, acceptedAt)
    }

    /** A client applied these. Throws if that cannot be stored, so the host keeps them for another try. */
    @Synchronized
    fun acknowledged(owner: String, ids: List<String>) {
        ids.mapNotNull { events[it]?.atMillis }.maxOrNull()?.let { acknowledgedThrough[owner] = maxOf(through(owner), it) }
        retire(ids)
        check(save()) { "fasting events not saved" }
    }

    /** The host made room for newer events; a watch that sends one of these again opens nothing. */
    @Synchronized
    fun dropped(ids: List<String>) {
        retire(ids)
        save()
    }

    /** Gives the host library what was kept, once when the app starts. */
    fun restore() {
        val kept = synchronized(this) { events.values.toList() }
        restoreInHost(kept)
    }

    private fun through(owner: String): Long = acknowledgedThrough[owner] ?: prefs.getLong(KEY_THROUGH + owner, 0L)

    private fun retire(ids: List<String>) {
        ids.forEach {
            events.remove(it)
            acknowledged.add(it)
        }
        while (acknowledged.size > MAX_ACKNOWLEDGED) acknowledged.remove(acknowledged.first())
    }

    private fun allowed(packageName: String): Boolean = clients.value.any {
        it.packageName == packageName && it.trust == OpenLinkTrust.TRUSTED && OpenLink.CAPABILITY_FASTING in it.capabilities
    }

    // Committed, not applied: a watch forgets an event as soon as this returns.
    @SuppressLint("ApplySharedPref", "UseKtx")
    private fun save(): Boolean {
        val editor = prefs.edit()
        acknowledgedThrough.forEach { (owner, at) -> editor.putLong(KEY_THROUGH + owner, at) }
        val current = held
        if (current == null) {
            editor.remove(KEY_PLAN)
        } else {
            val plan = current.plan
            editor.putString(
                KEY_PLAN,
                listOf(
                    current.owner,
                    current.absorbed.toString(),
                    current.acceptedAt.toString(),
                    plan.label,
                    plan.windows.joinToString(",") { "${it.startMillis}:${it.endMillis}" },
                    plan.mealReminderMillis.joinToString(","),
                    plan.waterReminderMillis.joinToString(","),
                ).joinToString("\t"),
            )
        }
        editor.putString(KEY_EVENTS, events.values.joinToString("\n") { "${it.id}\t${it.action.name}\t${it.atMillis}" })
        editor.putString(KEY_ACKNOWLEDGED, acknowledged.joinToString("\n"))
        val saved = editor.commit()
        if (saved) revision.value++
        return saved
    }

    // One line of seven tab-separated fields; a label has no control character.
    private fun readPlan(): Held? {
        val fields = prefs.getString(KEY_PLAN, null)?.split('\t') ?: return null
        if (fields.size != PLAN_FIELDS) return null
        fun times(text: String) = text.split(',').mapNotNull { it.toLongOrNull() }
        val windows = fields[4].split(',').mapNotNull { window ->
            val (start, end) = window.split(':').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            OpenLinkFastingWindow(start, end)
        }
        val plan = OpenLinkFastingPlan(windows, fields[3], times(fields[5]), times(fields[6])).valid()
        return Held(fields[0], plan, fields[1].toLongOrNull() ?: 0L, fields[2].toLongOrNull() ?: 0L)
    }

    private fun readEvents(): LinkedHashMap<String, OpenLinkFastingEvent> {
        val read = LinkedHashMap<String, OpenLinkFastingEvent>()
        prefs.getString(KEY_EVENTS, "").orEmpty().lines().forEach { line ->
            val fields = line.split('\t')
            if (fields.size != 3) return@forEach
            val action = OpenLinkFastingAction.entries.firstOrNull { it.name == fields[1] } ?: return@forEach
            val event = OpenLinkFastingEvent(fields[0], action, fields[2].toLongOrNull() ?: return@forEach).valid() ?: return@forEach
            read[event.id] = event
        }
        return read
    }

    private fun OpenLinkFastingPlan.toShared(absorbed: Long) = SharedFastingPlan(
        windows.map { SharedFastingWindow(it.startMillis, it.endMillis) },
        label,
        mealReminderMillis,
        waterReminderMillis,
        absorbed,
    )

    private fun SharedFastingAction.toLink() = when (this) {
        SharedFastingAction.START -> OpenLinkFastingAction.START
        SharedFastingAction.BREAK -> OpenLinkFastingAction.BREAK
        SharedFastingAction.STOP -> OpenLinkFastingAction.STOP
    }

    private companion object {
        const val PREFS = "link_fasting"
        const val KEY_PLAN = "plan"
        const val KEY_EVENTS = "events"
        const val KEY_ACKNOWLEDGED = "acknowledged"
        const val KEY_THROUGH = "through:"
        const val PLAN_FIELDS = 7
        const val MAX_ACKNOWLEDGED = 256
    }
}
