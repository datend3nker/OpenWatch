package tech.mmarca.openwatch.link

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.openlink.OpenLink
import tech.mmarca.openlink.OpenLinkPlan
import tech.mmarca.openlink.OpenLinkPlans
import tech.mmarca.openlink.OpenLinkTrust
import tech.mmarca.openlink.host.OpenLinkClientRecord
import tech.mmarca.openlink.host.OpenLinkHostCore
import tech.mmarca.openwatch.devices.core.SharedPlan
import tech.mmarca.openwatch.devices.core.SharedPlans

/**
 * The workout plans the apps connected over OpenLink share (version 6, capability `plans`): each
 * app's last list, replacing what it said before. A plan is a choice of the person, kept as sent;
 * [current] is what the watches get, and only from an app still trusted with `plans`, so a plan
 * goes with the permission. Read from memory, since a sync asks for it often.
 */
@Singleton
class LinkPlansStore(
    private val prefs: SharedPreferences,
    private val clients: StateFlow<List<OpenLinkClientRecord>>,
) : SharedPlans {

    @Inject
    constructor(@ApplicationContext context: Context, host: OpenLinkHostCore) :
        this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), host.clients)

    private var held: Map<String, List<OpenLinkPlan>> = prefs.all.mapNotNull { (owner, text) ->
        (text as? String)?.let { owner to read(it) }
    }.toMap()

    /** Takes [owner]'s list, which replaces its last; an empty list removes it. */
    @Synchronized
    fun accept(owner: String, plans: OpenLinkPlans) {
        val valid = plans.valid().plans
        held = if (valid.isEmpty()) held - owner else held + (owner to valid)
        prefs.edit { if (valid.isEmpty()) remove(owner) else putString(owner, write(valid)) }
    }

    @Synchronized
    override fun current(): List<SharedPlan> {
        val allowed = clients.value.filter { it.trust == OpenLinkTrust.TRUSTED && OpenLink.CAPABILITY_PLANS in it.capabilities }
        return allowed.sortedBy { it.packageName }
            .flatMap { held[it.packageName].orEmpty() }
            .distinctBy { it.name }
            .take(OpenLinkPlans.MAX_PLANS)
            .map { SharedPlan(it.name, it.goal, it.exerciseType) }
    }

    // A name has no control character, so a tab and a newline are free to separate; a list written before the type has two fields.
    private fun write(plans: List<OpenLinkPlan>): String = plans.joinToString("\n") { "${it.name}\t${it.goal}\t${it.exerciseType}" }

    private fun read(text: String): List<OpenLinkPlan> =
        OpenLinkPlans(text.lines().mapNotNull { line -> line.split('\t').takeIf { it.size in 2..3 }?.let { OpenLinkPlan(it[0], it[1], it.getOrNull(2)?.toIntOrNull() ?: OpenLinkPlan.ANY_TYPE) } }).valid().plans

    private companion object {
        const val PREFS = "link_plans"
    }
}
