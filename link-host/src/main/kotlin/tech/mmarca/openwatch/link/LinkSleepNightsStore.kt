package tech.mmarca.openwatch.link

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.openlink.OpenLink
import tech.mmarca.openlink.OpenLinkSleepNight
import tech.mmarca.openlink.OpenLinkSleepNights
import tech.mmarca.openlink.OpenLinkTrust
import tech.mmarca.openlink.host.OpenLinkClientRecord
import tech.mmarca.openlink.host.OpenLinkHostCore
import tech.mmarca.openwatch.devices.core.SharedSleepNight
import tech.mmarca.openwatch.devices.core.SharedSleepNights

/**
 * The sleep nights the apps connected over OpenLink share (version 10, capability `sleep`): each
 * app's last list, replacing what it said before, kept so a restart still has them. [current] is
 * what the watches get; an app no longer trusted with `sleep` loses its nights, at the next read. Read from memory, since a sync asks for it often.
 */
@Singleton
class LinkSleepNightsStore(
    private val prefs: SharedPreferences,
    private val clients: StateFlow<List<OpenLinkClientRecord>>,
) : SharedSleepNights {

    @Inject
    constructor(@ApplicationContext context: Context, host: OpenLinkHostCore) :
        this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), host.clients)

    private var held: Map<String, List<OpenLinkSleepNight>> = prefs.all.mapNotNull { (owner, text) ->
        (text as? String)?.let { owner to read(it) }
    }.toMap()

    /** Takes [owner]'s nights, which replace its last; an empty list removes them. */
    @Synchronized
    fun accept(owner: String, nights: OpenLinkSleepNights) {
        val valid = nights.valid().nights
        held = if (valid.isEmpty()) held - owner else held + (owner to valid)
        prefs.edit { if (valid.isEmpty()) remove(owner) else putString(owner, write(valid)) }
    }

    @Synchronized
    override fun current(): Map<Long, SharedSleepNight> {
        val allowed = clients.value.filter { it.trust == OpenLinkTrust.TRUSTED && OpenLink.CAPABILITY_SLEEP in it.capabilities }
        dropUnallowed(allowed.map { it.packageName }.toSet())
        val byDay = LinkedHashMap<Long, SharedSleepNight>()
        // The first package by name wins a date it shares with another app.
        for (client in allowed.sortedByDescending { it.packageName }) {
            for (night in held[client.packageName].orEmpty()) byDay[night.epochDay] = night.toShared()
        }
        return byDay
    }

    /**
     * The copy goes with the permission: an app that is blocked, forgotten or no longer allowed `sleep`
     * loses its nights, so a later grant shows only what it shares afterwards. The records are read
     * when the host is built, so an empty list here is the real one.
     */
    private fun dropUnallowed(allowed: Set<String>) {
        val gone = held.keys - allowed
        if (gone.isEmpty()) return
        held = held - gone
        prefs.edit { gone.forEach(::remove) }
    }

    private fun OpenLinkSleepNight.toShared() = SharedSleepNight(
        epochDay, asleepMinutes, awakeMinutes, remMinutes, lightMinutes, deepMinutes, inBedMinutes, bedStartMinute, bedEndMinute,
    )

    // One night per line, nine tab-separated fields, an unknown figure empty.
    private fun write(nights: List<OpenLinkSleepNight>): String = nights.joinToString("\n") {
        listOf(
            it.epochDay, it.asleepMinutes, it.awakeMinutes, it.remMinutes, it.lightMinutes, it.deepMinutes,
            it.inBedMinutes, it.bedStartMinute, it.bedEndMinute,
        ).joinToString("\t") { field -> field?.toString().orEmpty() }
    }

    private fun read(text: String): List<OpenLinkSleepNight> = OpenLinkSleepNights(
        text.lines().mapNotNull { line ->
            val f = line.split('\t')
            val day = f.getOrNull(0)?.toLongOrNull()
            if (f.size != FIELDS || day == null) {
                null
            } else {
                OpenLinkSleepNight(
                    day, f[1].toIntOrNull(), f[2].toIntOrNull(), f[3].toIntOrNull(), f[4].toIntOrNull(),
                    f[5].toIntOrNull(), f[6].toIntOrNull(), f[7].toIntOrNull(), f[8].toIntOrNull(),
                )
            }
        },
    ).valid().nights

    private companion object {
        const val PREFS = "link_sleep_nights"
        const val FIELDS = 9
    }
}
