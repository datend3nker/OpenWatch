package tech.mmarca.openwatch.devices.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Which workouts' minutes OpenLink's `ascent.minute` and `steps.minute` observations carry: the
 * ski sports, and no others, so nothing but a ski day's minutes ever leaves the app. Cross-country
 * skiing shares type 61 and is excluded by the workout's sport id where the workout is read.
 * The numbers are Health Connect's exercise types (skiing 61, snowboarding 62).
 */
object SkiSports {
    private val PUBLISHED = setOf(61, 62)

    fun publishes(exerciseType: Int): Boolean = exerciseType in PUBLISHED
}

/**
 * One minute of a ski workout: its start, the metres the watch climbed in it ([metres], null when
 * the watch sent none) and the steps ([steps], null likewise). Ascent in a minute with no
 * steps is what a lift ride looks like.
 */
data class SkiMinute(val startMillis: Long, val metres: Double?, val steps: Int?)

/**
 * The minutes of the ski workouts the watch recorded, kept for OpenLink's minute observations: no
 * Health Connect record holds a chairlift minute (the ascent credit needs steps). Only minutes inside
 * a ski workout's time are given to it ([SkiSports]). Bounded: the newest [MAX_MINUTES] stay (a four hour
 * day is some 240). A minute at the same start is merged, a field the new one lacks keeps its old value,
 * so a sync that comes again changes nothing. [minutes] is the memory a binder thread reads.
 */
@Singleton
class SkiMinuteStore(private val prefs: SharedPreferences) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE))

    private val held = MutableStateFlow(read())

    /** The kept minutes, oldest first. */
    val minutes: StateFlow<List<SkiMinute>> get() = held

    /** Keeps [ascent] (start millis to metres) and [steps] (start millis to steps) of one ski workout's minutes. */
    @Synchronized
    fun add(ascent: Map<Long, Double>, steps: Map<Long, Int>) {
        if (ascent.isEmpty() && steps.isEmpty()) return
        val byStart = held.value.associateByTo(HashMap()) { it.startMillis }
        for (start in ascent.keys + steps.keys) {
            if (start <= 0L) continue
            val old = byStart[start]
            val metres = ascent[start]?.takeIf { it >= 0.0 && it.isFinite() }?.let { Math.round(it * 10) / 10.0 } ?: old?.metres
            val count = steps[start]?.takeIf { it >= 0 } ?: old?.steps
            if (metres != null || count != null) byStart[start] = SkiMinute(start, metres, count)
        }
        val all = byStart.values.sortedBy { it.startMillis }.takeLast(MAX_MINUTES)
        if (all == held.value) return
        prefs.edit { putString(KEY_MINUTES, all.joinToString(SEPARATOR) { "${it.startMillis}:${it.metres?.let { m -> Math.round(m * 10) } ?: ""}:${it.steps ?: ""}" }) }
        held.value = all
    }

    private fun read(): List<SkiMinute> =
        prefs.getString(KEY_MINUTES, null).orEmpty().split(SEPARATOR).mapNotNull { part ->
            val f = part.split(':').takeIf { it.size == 3 } ?: return@mapNotNull null
            val start = f[0].toLongOrNull() ?: return@mapNotNull null
            SkiMinute(start, f[1].toLongOrNull()?.let { it / 10.0 }, f[2].toIntOrNull())
        }

    companion object {
        const val MAX_MINUTES: Int = 2_000
        private const val PREFS_FILE = "ski_minutes"
        private const val KEY_MINUTES = "minutes"
        private const val SEPARATOR = ","
    }
}
