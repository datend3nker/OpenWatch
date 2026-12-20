package tech.mmarca.openwatch.devices.core.woke

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the wearer said about a wake-up, or what the alarm clock proved ([automatic]); [atMillis] is when it was settled. */
data class WokeAnswer(val natural: Boolean, val automatic: Boolean, val atMillis: Long)

/** A night's wake-up, keyed by [day] (the wake-up's local epoch day), with its answer once there is one. */
data class WokeEntry(val day: Long, val wakeMillis: Long, val answer: WokeAnswer?)

/** Hears every change, to take down or post what shows the question. */
fun interface WokeQuestionObserver {
    fun onChange(now: Instant)
}

/**
 * "Did you wake up by yourself?", one question per night, whoever answers: the watch, the phone's notification or the
 * card in the app all end in [answer], so a night answered anywhere is answered everywhere. Rules: a night is asked
 * only [SETTLE_MILLIS] after its wake-up and only while it is the latest one ([noteWake] closes the one before: an
 * answer is attributed to the wake-up it follows, so a question for an older night is never left to be answered after
 * the next wake-up); an answer is never lost (kept [KEEP_DAYS] days) and the later answer to a night wins, so
 * a correction on the phone replaces the watch's. Bounded; kept in SharedPreferences, without them (a test) in memory only.
 */
@Singleton
class WokeQuestionStore(
    private val prefs: SharedPreferences?,
    private val observers: Set<WokeQuestionObserver> = emptySet(),
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        observers: @JvmSuppressWildcards Set<WokeQuestionObserver>,
    ) : this(context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE), observers)

    private val held = MutableStateFlow(read())

    /** Every night kept, oldest first. */
    val entries: StateFlow<List<WokeEntry>> get() = held

    /**
     * A wake-up the phone found at [wakeMillis], seen at [nowMillis]. A night already kept (answered or not) is left as it is.
     * Older than [MAX_AGE_MILLIS] or in the future is no question. A newer wake-up closes the open ones before it.
     */
    @Synchronized
    fun noteWake(wakeMillis: Long, nowMillis: Long, zone: ZoneId) {
        if (wakeMillis <= 0L || nowMillis - wakeMillis > MAX_AGE_MILLIS || wakeMillis > nowMillis) return
        val day = dayOf(wakeMillis, zone)
        if (held.value.any { it.day == day }) return
        val closed = held.value.filter { it.answer != null || it.wakeMillis > wakeMillis }
        keep((closed + WokeEntry(day, wakeMillis, null)).sortedBy { it.wakeMillis }, nowMillis)
    }

    /**
     * The answer for the night of the wake-up at [wakeMillis]. False when it changes nothing: an older answer than the one
     * kept, or one that repeats it. The night is kept when only the answer is known (the watch's own wake-up).
     */
    @Synchronized
    fun answer(wakeMillis: Long, natural: Boolean, automatic: Boolean, atMillis: Long, zone: ZoneId): Boolean {
        if (wakeMillis <= 0L || atMillis < wakeMillis) return false
        val day = dayOf(wakeMillis, zone)
        val before = held.value.firstOrNull { it.day == day }
        val kept = before?.answer
        if (kept != null) {
            // The clock's proof is the weakest answer: the wearer's own replaces it whenever it came, and never the reverse.
            val replaces = when {
                kept.automatic && !automatic -> true
                !kept.automatic && automatic -> false
                else -> atMillis >= kept.atMillis && (kept.natural != natural || kept.automatic != automatic)
            }
            if (!replaces) return false
        }
        val entry = WokeEntry(day, before?.wakeMillis ?: wakeMillis, WokeAnswer(natural, automatic, atMillis))
        keep((held.value.filter { it.day != day } + entry).sortedBy { it.wakeMillis }, atMillis)
        return true
    }

    /** The answer for the night of [day] given on the phone's card or notification: the wake-up is the entry's own. */
    @Synchronized
    fun answerDay(day: Long, natural: Boolean, nowMillis: Long, zone: ZoneId): Boolean {
        val entry = held.value.firstOrNull { it.day == day } ?: return false
        return answer(entry.wakeMillis, natural, false, nowMillis, zone)
    }

    /**
     * The night to ask about at [nowMillis]: the latest one, unanswered, up for [SETTLE_MILLIS], not older than [MAX_AGE_MILLIS],
     * and only in the day ([DAY_START_HOUR] to [DAY_END_HOUR] local time): nobody is asked at night.
     */
    fun open(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): WokeEntry? {
        val hour = Instant.ofEpochMilli(nowMillis).atZone(zone).hour
        if (hour < DAY_START_HOUR || hour >= DAY_END_HOUR) return null
        return held.value.lastOrNull()?.takeIf { it.answer == null && nowMillis - it.wakeMillis in SETTLE_MILLIS..MAX_AGE_MILLIS }
    }

    /** Time has passed: whatever shows the question looks again. */
    fun refresh(nowMillis: Long) = observers.forEach { it.onChange(Instant.ofEpochMilli(nowMillis)) }

    /** The days the wearer's answer is known for, newest first (what the watch is told, so it does not ask them again). */
    fun answeredDays(): List<Long> = held.value.filter { it.answer != null }.map { it.day }.sortedDescending()

    private fun keep(all: List<WokeEntry>, nowMillis: Long) {
        val kept = all.filter { nowMillis - it.wakeMillis <= KEEP_DAYS * DAY_MILLIS }.takeLast(MAX_ENTRIES)
        prefs?.edit { putString(KEY_ENTRIES, kept.joinToString(SEPARATOR) { encode(it) }) }
        held.value = kept
        refresh(nowMillis)
    }

    private fun read(): List<WokeEntry> =
        prefs?.getString(KEY_ENTRIES, null).orEmpty().split(SEPARATOR).mapNotNull(::decode).sortedBy { it.wakeMillis }

    companion object {
        /** The wearer has been up this long before the phone asks. */
        const val SETTLE_MILLIS = 15 * 60_000L

        /** A question older than this is gone (the answer's reach in the link: [tech.mmarca.openwatch.wearlink.WearLinkWokeQuestion.MAX_AGO_MINUTES]). */
        const val MAX_AGE_MILLIS = 36 * 60 * 60_000L

        /** Answers outlive their question: the sleep need reads 60 days. */
        const val KEEP_DAYS = 70L
        const val MAX_ENTRIES = 100
        const val DAY_START_HOUR = 7
        const val DAY_END_HOUR = 22
        private const val DAY_MILLIS = 24 * 60 * 60_000L
        private const val PREFS_FILE = "woke_question"
        private const val KEY_ENTRIES = "entries"
        private const val SEPARATOR = ";"

        fun dayOf(wakeMillis: Long, zone: ZoneId): Long = Instant.ofEpochMilli(wakeMillis).atZone(zone).toLocalDate().toEpochDay()

        private fun encode(e: WokeEntry): String {
            val a = e.answer
            return if (a == null) "${e.day},${e.wakeMillis},0,0" else "${e.day},${e.wakeMillis},${a.atMillis},${(if (a.natural) 1 else 0) + (if (a.automatic) 2 else 0)}"
        }

        private fun decode(text: String): WokeEntry? {
            val f = text.split(',')
            if (f.size != 4) return null
            val day = f[0].toLongOrNull() ?: return null
            val wake = f[1].toLongOrNull()?.takeIf { it > 0L } ?: return null
            val at = f[2].toLongOrNull() ?: return null
            val flags = f[3].toIntOrNull() ?: return null
            return WokeEntry(day, wake, if (at > 0L) WokeAnswer(flags and 1 == 1, flags and 2 == 2, at) else null)
        }
    }
}
