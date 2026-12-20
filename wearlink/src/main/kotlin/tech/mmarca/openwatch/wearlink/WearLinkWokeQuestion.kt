package tech.mmarca.openwatch.wearlink

/**
 * The morning question "Did you wake up by yourself?" and how its answer travels. Both sides in the existing paths, so
 * an older peer breaks nothing:
 *
 * - Back: a [WearLinkEntry.Type.WOKE_ANSWER] entry in `SINCE lg`. Its time is when the wearer answered (or when the watch
 *   settled it, [alarmProof]). The value is `(minutes the wake-up was before the answer) * 4 + natural + 2 * automatic + 1`
 *   in thousandths (`natural`: 1 when nothing woke the wearer; `automatic`: 1 when nobody was asked because an alarm
 *   clearly rang); there is no second value. The phone reads the night off the wake-up's local day. An older phone drops an
 *   entry type it does not know.
 * - Out: `SET_PREF woke_answered <value>` ([KEY]), sent only to a watch whose hello announced [CAP]: the days (epoch days of
 *   the wake-up, up to [MAX_DAYS], newest first, joined with `_`) the phone has an answer for, `0` for none, so a question
 *   answered on the phone is not asked on the watch.
 */
object WearLinkWokeQuestion {
    /** The capability a watch announces when it asks the morning question and keeps the phone's answered days. */
    const val CAP: String = "wq"

    /** The preference key the answered days travel under. */
    const val KEY: String = "woke_answered"

    const val NONE: String = "0"
    const val MAX_DAYS: Int = 4

    /** An answer to a wake-up older than this (36 hours) is no answer: the day it belongs to is long past. */
    const val MAX_AGO_MINUTES: Long = 2_160L

    /** The alarm that rang counts as the reason to wake when it rang this long before the wake-up at most, or this long after it at least. */
    const val PROOF_BEFORE_MILLIS: Long = 15 * 60_000L
    const val PROOF_AFTER_MILLIS: Long = 60_000L

    /** A look at the alarm clock counts for an alarm when it was taken no longer than this before the alarm's time. */
    const val PROOF_LOOK_MILLIS: Long = 35 * 60_000L

    /** The wearer's answer: the wake-up's minute (since the epoch), whether nothing woke them, and whether nobody had to be asked. */
    data class Answer(val wakeMinute: Long, val natural: Boolean, val automatic: Boolean) {
        val wakeMillis: Long get() = wakeMinute * MINUTE_MILLIS
    }

    /** The preference value for [days], newest first, at most [MAX_DAYS]. */
    fun format(days: List<Long>): String {
        val valid = days.filter { it > 0L }.distinct().take(MAX_DAYS)
        return if (valid.isEmpty()) NONE else valid.joinToString("_")
    }

    /** The days in a preference value; null for a value that is not one. */
    fun parse(value: String): List<Long>? {
        if (value == NONE) return emptyList()
        val days = value.split('_').map { it.toLongOrNull()?.takeIf { day -> day > 0L } ?: return null }
        return days.takeIf { it.size <= MAX_DAYS }
    }

    /** The entry for an answer given at [answeredAtMillis] to the wake-up at [wakeMillis]; null when that is older than [MAX_AGO_MINUTES] or in the future. */
    fun answer(wakeMillis: Long, natural: Boolean, answeredAtMillis: Long, automatic: Boolean = false): WearLinkEntry? {
        val ago = answeredAtMillis / MINUTE_MILLIS - wakeMillis / MINUTE_MILLIS
        if (ago !in 0..MAX_AGO_MINUTES || wakeMillis <= 0L) return null
        val coded = ago * 4 + (if (natural) 1 else 0) + (if (automatic) 2 else 0) + 1
        return WearLinkEntry(answeredAtMillis, WearLinkEntry.Type.WOKE_ANSWER, coded * 1_000L, null, measured = false)
    }

    /** The answer a [WearLinkEntry.Type.WOKE_ANSWER] entry holds; null for any other entry or an unreadable one. */
    fun answered(entry: WearLinkEntry): Answer? {
        if (entry.type != WearLinkEntry.Type.WOKE_ANSWER || !validAnswer(entry.value1000, entry.second1000)) return null
        val coded = entry.value1000 / 1_000L - 1
        return Answer(entry.epochMillis / MINUTE_MILLIS - coded / 4, natural = coded % 2 == 1L, automatic = coded / 2 % 2 == 1L)
    }

    /** Whether the numbers are those of an answer; the entry parser's check. */
    internal fun validAnswer(valueThousandths: Long, secondThousandths: Long?): Boolean =
        secondThousandths == null && valueThousandths % 1_000L == 0L &&
            (valueThousandths / 1_000L - 1) in 0..(MAX_AGO_MINUTES * 4 + 3)

    /**
     * Whether an alarm clock clearly woke the wearer at [wakeMillis], so nobody has to be asked: an alarm [alarmTimes] (time it
     * was set for, and the look that saw it, `sampledAt` to `setFor`) was set for a time from [PROOF_BEFORE_MILLIS] before the wake-up
     * to [PROOF_AFTER_MILLIS] after it, and the last look at the clock before that time still showed it, taken at most
     * [PROOF_LOOK_MILLIS] before it (an alarm switched off before it rang shows another time by then). An alarm that
     * rings after the wearer is up proves nothing. False means "unknown", never "woke by themselves".
     */
    fun alarmProof(wakeMillis: Long, looks: List<Pair<Long, Long?>>): Boolean {
        val times = looks.mapNotNull { it.second }.distinct().filter { it in wakeMillis - PROOF_BEFORE_MILLIS..wakeMillis + PROOF_AFTER_MILLIS }
        return times.any { time ->
            val last = looks.filter { it.first <= time }.maxByOrNull { it.first } ?: return@any false
            last.second == time && time - last.first <= PROOF_LOOK_MILLIS
        }
    }

    private const val MINUTE_MILLIS = 60_000L
}
