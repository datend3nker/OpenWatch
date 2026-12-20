package tech.mmarca.openwatch.wearlink

/**
 * The questions the phone has for the wearer about a nap the estimate found ("Did you sleep from A to B?"), and how
 * the watch answers them. Both sides in the existing paths, so an older peer breaks nothing:
 *
 * - Out: `SET_PREF nap_questions <value>` ([KEY]), sent only to a watch whose hello announced [CAP]. The value is
 *   `0` for no open question, or up to [MAX_QUESTIONS] questions, each `<fromMinute>_<toMinute>` (minutes since the epoch),
 *   oldest first, joined with `_`: an even count of numbers. A watch that does not know the key refuses it, so the
 *   phone does not send it to one that did not announce [CAP].
 * - Back: a [WearLinkEntry.Type.NAP_ANSWER] entry in `SINCE lg`. Its time is when the wearer answered (the log is pulled by
 *   time, so a nap's own, older, start would never be read). The value is `(minutes the nap began before the answer) * 2 + 1`
 *   for yes and `... * 2` for no, in thousandths; the second value the nap's length in minutes (thousandths). An older phone
 *   drops an entry type it does not know.
 */
object WearLinkNapQuestions {
    /** The capability a watch announces when it asks nap questions and keeps the phone's. */
    const val CAP: String = "nq"

    /** The preference key the question list travels under. */
    const val KEY: String = "nap_questions"

    const val NONE: String = "0"
    const val MAX_QUESTIONS: Int = 4

    /** A nap begun longer ago than this is no longer asked about (three days, with room). */
    const val MAX_AGO_MINUTES: Long = 5_000L

    /** A nap is 10 minutes to 6 hours long, as an answer's length says (thousandths of minutes). */
    val LENGTH_RANGE1000: LongRange = 10_000L..360_000L

    /** One question: a span in epoch minutes. */
    data class Question(val fromMinute: Long, val toMinute: Long) {
        val fromMillis: Long get() = fromMinute * MINUTE_MILLIS
        val toMillis: Long get() = toMinute * MINUTE_MILLIS
        val minutes: Long get() = toMinute - fromMinute
    }

    /** The preference value for [questions]: at most [MAX_QUESTIONS], each a valid span. */
    fun format(questions: List<Question>): String {
        val valid = questions.filter { it.isValid }.take(MAX_QUESTIONS)
        if (valid.isEmpty()) return NONE
        return valid.joinToString("_") { "${it.fromMinute}_${it.toMinute}" }
    }

    /** The questions in a preference value; null for a value that is not one (an odd count, a number that is not one, a bad span). */
    fun parse(value: String): List<Question>? {
        if (value == NONE) return emptyList()
        val numbers = value.split('_').map { it.toLongOrNull() ?: return null }
        if (numbers.size % 2 != 0 || numbers.size / 2 > MAX_QUESTIONS) return null
        val questions = numbers.chunked(2).map { Question(it[0], it[1]) }
        return questions.takeIf { all -> all.all { it.isValid } }
    }

    /**
     * The answer entry for [question]: [slept] yes or no, answered at [answeredAtMillis]. Null when the question is older than
     * [MAX_AGO_MINUTES] or in the future.
     */
    fun answer(question: Question, slept: Boolean, answeredAtMillis: Long): WearLinkEntry? {
        val ago = answeredAtMillis / MINUTE_MILLIS - question.fromMinute
        if (ago !in 0..MAX_AGO_MINUTES || !question.isValid) return null
        return WearLinkEntry(answeredAtMillis, WearLinkEntry.Type.NAP_ANSWER, (ago * 2 + if (slept) 1 else 0) * 1_000L, question.minutes * 1_000L, measured = false)
    }

    /** The question and the answer a [WearLinkEntry.Type.NAP_ANSWER] entry holds; null for any other entry or an unreadable one. */
    fun answered(entry: WearLinkEntry): Pair<Question, Boolean>? {
        if (entry.type != WearLinkEntry.Type.NAP_ANSWER) return null
        val minutes = (entry.second1000 ?: return null) / 1_000L
        val coded = entry.value1000 / 1_000L
        val ago = coded / 2
        val from = entry.epochMillis / MINUTE_MILLIS - ago
        return Question(from, from + minutes) to (coded % 2 == 1L)
    }

    /** Whether [entry]'s numbers are those of an answer; the entry parser's check. */
    internal fun validAnswer(valueThousandths: Long, secondThousandths: Long?): Boolean =
        valueThousandths % 1_000L == 0L && valueThousandths / 2_000L <= MAX_AGO_MINUTES &&
            secondThousandths != null && secondThousandths % 1_000L == 0L && secondThousandths in LENGTH_RANGE1000

    private val Question.isValid: Boolean
        get() = fromMinute > 0 && minutes * 1_000L in LENGTH_RANGE1000

    private const val MINUTE_MILLIS = 60_000L
}
