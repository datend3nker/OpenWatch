package tech.mmarca.openwatch.wearlink

/**
 * Whether the watch's own alarm clock had an alarm set when the watch looked: [sampledAtMillis] is when it
 * looked, [setForMillis] the time of the next alarm it saw, or null when none was set. The same two figures
 * the phone keeps for its own clock, so the phone merges the two kinds of sample into one observation.
 */
data class WearLinkAlarmSample(val sampledAtMillis: Long, val setForMillis: Long?) {
    val alarmSet: Boolean get() = setForMillis != null
}

/**
 * The `AL` line, one a look, served to `SINCE al` ([CAP]):
 *
 * `AL <sampledAtMillis> <setForMillis|->`
 *
 * A watch announces the capability only when it keeps such samples, and a phone that does not know
 * it never asks, so neither side of an older pairing changes. Fields after the known ones are ignored, so a
 * later field (the wearer's answer to whether the morning's wake was their own) can be added without a new series.
 */
object WearLinkAlarmSamples {

    /** The series key the watch announces and the phone pulls: `SINCE al`. */
    const val CAP: String = "al"

    const val WORD: String = "AL"

    private const val NO_ALARM = "-"
    private const val FIELDS = 3

    fun format(sample: WearLinkAlarmSample): String = "$WORD ${sample.sampledAtMillis} ${sample.setForMillis ?: NO_ALARM}"

    /** Null unless [line] is a well-formed `AL` line: a look's time above zero, and an alarm time above zero or `-`. */
    fun parse(line: String): WearLinkAlarmSample? {
        val f = line.trim().split(' ').filter { it.isNotEmpty() }
        if (f.size < FIELDS || f[0] != WORD) return null
        val at = f[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val setFor = if (f[2] == NO_ALARM) null else f[2].toLongOrNull()?.takeIf { it > 0 } ?: return null
        return WearLinkAlarmSample(at, setFor)
    }
}
