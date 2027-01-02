package tech.mmarca.openwatch.wear

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * The cardio load of the last [KEEP_DAYS] days by day number. It outlives the heart rate it came
 * from (a week), since the training status compares a week with four. Two scores are kept per day:
 * the watch's own and the one the phone's app worked out ([phone]). A day that is over shows the
 * phone's, so both say the same. Today shows the higher, since a load only grows and the watch has
 * beats the phone has not synced yet.
 */
class CardioLoadHistory(private val prefs: SharedPreferences?) {

    constructor(context: Context) : this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE))

    private val own = load(OWN)
    private val phone = load(PHONE)

    /** Keeps the phone's score of [day], replacing what it said before: it may also correct it downwards. */
    @Synchronized
    fun phone(day: Long, load: Int) {
        if (phone.put(day, load) != load) prefs?.edit { putInt(PHONE + day, load) }
    }

    /** Takes the watch's own [loads] in, drops what is older than [today]'s window, and gives every kept day. */
    @Synchronized
    fun merge(loads: Map<Long, Int>, today: Long): Map<Long, Int> {
        val raised = loads.filter { (day, load) -> load > (own[day] ?: -1) }
        own.putAll(raised)
        val oldOwn = own.keys.filter { it <= today - KEEP_DAYS }
        val oldPhone = phone.keys.filter { it <= today - KEEP_DAYS }
        own.keys.removeAll(oldOwn.toSet())
        phone.keys.removeAll(oldPhone.toSet())
        prefs?.edit {
            for ((day, load) in raised) putInt(OWN + day, load)
            for (day in oldOwn) remove(OWN + day)
            for (day in oldPhone) remove(PHONE + day)
        }
        return (own.keys + phone.keys).associateWith { day ->
            val shared = phone[day]
            if (shared != null && day != today) shared else maxOf(shared ?: 0, own[day] ?: 0)
        }
    }

    private fun load(prefix: String): HashMap<Long, Int> = HashMap(
        prefs?.all.orEmpty().entries
            .filter { it.key.startsWith(prefix) }
            .mapNotNull { (key, value) -> key.removePrefix(prefix).toLongOrNull()?.let { day -> (value as? Int)?.let { day to it } } }
            .toMap(),
    )

    companion object {
        const val PREFS = "wear_cardio_load"
        const val KEEP_DAYS = 28
        private const val OWN = "own_"
        private const val PHONE = "phone_"
    }
}
