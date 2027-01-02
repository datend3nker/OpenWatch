package tech.mmarca.openwatch.link

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.openlink.OpenLink
import tech.mmarca.openlink.OpenLinkDay
import tech.mmarca.openlink.OpenLinkDayFigures
import tech.mmarca.openlink.OpenLinkTrust
import tech.mmarca.openlink.host.OpenLinkClientRecord
import tech.mmarca.openlink.host.OpenLinkHostCore
import tech.mmarca.openwatch.devices.core.SharedDayFigures

/**
 * The figures per day the apps connected over OpenLink share: each app's last list, kept so a
 * restart still has them. An app no longer trusted with `day-figures` loses its list at the next read.
 */
@Singleton
class LinkDayFiguresStore(
    private val prefs: SharedPreferences,
    private val clients: StateFlow<List<OpenLinkClientRecord>>,
) : SharedDayFigures {

    @Inject
    constructor(@ApplicationContext context: Context, host: OpenLinkHostCore) :
        this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), host.clients)

    /** Takes [owner]'s days, which replace its last; an empty list removes them. */
    @Synchronized
    fun accept(owner: String, figures: OpenLinkDayFigures) {
        val days = figures.valid().days
        prefs.edit {
            if (days.isEmpty()) remove(owner) else putString(owner, days.joinToString("\n") { "${it.epochDay}\t${it.cardioLoad}" })
        }
    }

    @Synchronized
    override fun cardioLoads(): Map<Long, Int> {
        val allowed = clients.value.filter { it.trust == OpenLinkTrust.TRUSTED && OpenLink.CAPABILITY_DAY_FIGURES in it.capabilities }
            .map { it.packageName }.toSet()
        val gone = prefs.all.keys - allowed
        if (gone.isNotEmpty()) prefs.edit { gone.forEach(::remove) }
        val byDay = HashMap<Long, Int>()
        // The first package by name wins a date it shares with another app.
        for (owner in allowed.sortedDescending()) {
            for (day in read(prefs.getString(owner, null).orEmpty())) day.cardioLoad?.let { byDay[day.epochDay] = it }
        }
        return byDay
    }

    private fun read(text: String): List<OpenLinkDay> = OpenLinkDayFigures(
        text.lines().mapNotNull { line ->
            val fields = line.split('\t')
            fields[0].toLongOrNull()?.let { OpenLinkDay(it, fields.getOrNull(1)?.toIntOrNull()) }
        },
    ).valid().days

    private companion object {
        const val PREFS = "link_day_figures"
    }
}
