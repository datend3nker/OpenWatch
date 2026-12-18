package tech.mmarca.openwatch.devices.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A morning sleep rating the wearer logged on the watch: 1 to 5 stars, at [atMillis], on [deviceId]. */
data class SleepRating(val atMillis: Long, val stars: Int, val deviceId: String?)

/**
 * The sleep ratings the watches sent. No Health Connect record holds one, so the phone keeps
 * them here for OpenLink's `sleep.rating` observation. Bounded: the newest [MAX_RATINGS] stay.
 * A rating at the same time on the same device replaces the earlier (a sync that comes again).
 * [ratings] is the memory a binder thread reads.
 */
@Singleton
class SleepRatingStore(private val prefs: SharedPreferences) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE))

    private val held = MutableStateFlow(read())

    /** The kept ratings, oldest first. */
    val ratings: StateFlow<List<SleepRating>> get() = held

    /** Keeps [rating]; one outside 1 to 5 is dropped. */
    @Synchronized
    fun add(rating: SleepRating) {
        if (rating.stars !in 1..5 || rating.atMillis <= 0L) return
        val all = (held.value.filterNot { it.atMillis == rating.atMillis && it.deviceId == rating.deviceId } + rating)
            .sortedBy { it.atMillis }
            .takeLast(MAX_RATINGS)
        prefs.edit { putString(KEY_RATINGS, all.joinToString(SEPARATOR) { "${it.atMillis}:${it.stars}:${it.deviceId.orEmpty()}" }) }
        held.value = all
    }

    private fun read(): List<SleepRating> =
        prefs.getString(KEY_RATINGS, null).orEmpty().split(SEPARATOR).mapNotNull { part ->
            val f = part.split(':', limit = 3).takeIf { it.size == 3 } ?: return@mapNotNull null
            val at = f[0].toLongOrNull() ?: return@mapNotNull null
            val stars = f[1].toIntOrNull()?.takeIf { it in 1..5 } ?: return@mapNotNull null
            SleepRating(at, stars, f[2].ifEmpty { null })
        }

    companion object {
        const val MAX_RATINGS: Int = 400
        private const val PREFS_FILE = "sleep_ratings"
        private const val KEY_RATINGS = "ratings"
        private const val SEPARATOR = ","
    }
}
