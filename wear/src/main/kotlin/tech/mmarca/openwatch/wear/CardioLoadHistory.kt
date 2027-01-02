package tech.mmarca.openwatch.wear

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * The cardio load of the last [KEEP_DAYS] days by day number. It outlives the heart rate it came
 * from (a week), since the training status compares a week with four. The watch's own score and
 * the phone's for a day are reconciled by keeping the higher one: a day's load only grows, and
 * neither side counts more than happened.
 */
class CardioLoadHistory(private val prefs: SharedPreferences?) {

    constructor(context: Context) : this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    private val days: MutableMap<Long, Int> = prefs?.all.orEmpty().entries
        .mapNotNull { (key, value) -> key.toLongOrNull()?.let { day -> (value as? Int)?.let { day to it } } }
        .toMap(HashMap())

    /** Takes [loads] in, drops what is older than [today]'s window, and gives every kept day. */
    @Synchronized
    fun merge(loads: Map<Long, Int>, today: Long): Map<Long, Int> {
        val raised = loads.filter { (day, load) -> day > today - KEEP_DAYS && load > (days[day] ?: -1) }
        val old = days.keys.filter { it <= today - KEEP_DAYS }
        days.putAll(raised)
        days.keys.removeAll(old.toSet())
        if (raised.isNotEmpty() || old.isNotEmpty()) {
            prefs?.edit {
                for ((day, load) in raised) putInt(day.toString(), load)
                for (day in old) remove(day.toString())
            }
        }
        return days.toMap()
    }

    companion object {
        const val PREFS = "wear_cardio_load"
        const val KEEP_DAYS = 28
    }
}
