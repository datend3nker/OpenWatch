package tech.mmarca.openwatch.wearlink

/**
 * What the phone knows of one local day and the watch shows on its own
 * screens, since it cannot work them out itself: the night that ended on the
 * day (asleep, and the minutes of each stage), the resting heart rate, and
 * the active energy and distance Health Connect holds for the day, from any
 * app, and the night's skin temperature against the wearer's baseline as the
 * phone writes it to Health Connect ([skinDelta100], hundredths of a degree
 * Celsius), or the nights that baseline still needs ([skinNightsNeeded]).
 * Null is "not known". [epochDay] is the local date's day number.
 */
data class DaySummary(
    val epochDay: Long,
    val sleepMinutes: Int? = null,
    val awakeMinutes: Int? = null,
    val remMinutes: Int? = null,
    val lightMinutes: Int? = null,
    val deepMinutes: Int? = null,
    val restingBpm: Int? = null,
    val activeKcal: Int? = null,
    val distanceMetres: Int? = null,
    val skinDelta100: Int? = null,
    val skinNightsNeeded: Int? = null,
    /** The night's whole span in bed, minutes; null from an older phone or without a night. */
    val bedMinutes: Int? = null,
    /** Local minute of the day the night began and ended (0..1439), as the phone's zone had it. */
    val bedStartMinute: Int? = null,
    val bedEndMinute: Int? = null,
    /**
     * The starts, epoch seconds, of the watch workouts whose energy the phone wrote and [activeKcal] therefore holds:
     * those that began on the day or the one before it. The watch adds its own estimate only for the others.
     * Null is "not known" (an older phone): [activeKcal] then stands alone.
     */
    val includedWorkouts: List<Long>? = null,
    /**
     * The start, epoch seconds, of the newest step minute whose walking energy the phone wrote: the watch adds its own
     * for later minutes. 0 when the phone holds none, null when not known.
     */
    val walkedUntil: Long? = null,
    /** The day's cardio load as the phone scores it from Health Connect; null from an older phone or a day without one. */
    val cardioLoad: Int? = null,
    /** The median resting heart rate of the last 30 days, which a day without its own is scored with. */
    val restingBaselineBpm: Int? = null,
)

/**
 * The phone's figures for one day, pushed to the watch after a sync:
 *
 * `PUT_DAY <epochDay> <sleep> <awake> <rem> <light> <deep> <restingBpm> <activeKcal> <distanceMetres> <skinDelta100> <skinNightsNeeded>
 * <bedMinutes> <bedStartMinute> <bedEndMinute> <includedWorkouts> <walkedUntil> <cardioLoad> <restingBaselineBpm>`
 * → `DAY_OK`, or `ERROR bad_request` for a line the watch does not take.
 *
 * Each value is a whole number or `-` for none: minutes of the night (each at
 * most a day's), beats per minute, kilocalories and metres. Only a watch that
 * announces [WearLinkProtocol.CAP_DAY_SUMMARY] is asked. Added without a
 * version bump: a watch that does not know `dy` is never sent it. A reader
 * takes the fields it knows and ignores any after them, so the line may grow
 * at its end; the two skin fields came that way, and a line without them (an
 * older phone) reads them as not known. The workouts came the same way: `-` not
 * known, `.` none, else their starts in seconds, base 36, comma separated.
 */
object WearLinkDaily {

    const val PUT_DAY: String = "PUT_DAY"
    const val DAY_OK: String = "DAY_OK"

    /** The most minutes a night's value may hold: a day's. */
    const val MAX_MINUTES: Int = 24 * 60

    /** The most active energy a day may hold, kilocalories. */
    const val MAX_KCAL: Int = 20_000

    /** The most distance a day may hold, metres. */
    const val MAX_DISTANCE_METRES: Int = 500_000

    private const val NO_VALUE = "-"
    private const val FIELDS = 10

    /** The skin fields after [FIELDS], optional: an older phone sends none. */
    private const val SKIN_FIELDS = 2

    /** The bed fields after the skin ones, optional the same way: the span, and the minutes of the day it began and ended. */
    private const val BED_FIELDS = 3
    const val MAX_MINUTE_OF_DAY = 1439

    /** The most workouts a day's line names, which keeps it under [WearLinkProtocol.MAX_LINE_LENGTH]; more are sent as not known. */
    const val MAX_INCLUDED_WORKOUTS: Int = 40
    /** The highest cardio load a day's line holds. */
    const val MAX_CARDIO_LOAD: Int = 9999
    private const val MAX_BPM_BASELINE = 300
    private const val NO_WORKOUTS = "."
    private const val RADIX = 36

    /** The widest variation a night may hold, hundredths of a degree either way. */
    const val MAX_SKIN_DELTA100: Int = 1000

    /** The most nights a baseline may still need. */
    const val MAX_SKIN_NIGHTS_NEEDED: Int = 30

    /** The most a value may be, in the line's order after the day: five night stages, the resting rate, energy, distance. */
    private val LIMITS = List(5) { MAX_MINUTES } + listOf(WearLinkProtocol.MAX_BPM, MAX_KCAL, MAX_DISTANCE_METRES)

    fun format(day: DaySummary): String = listOf(
        PUT_DAY,
        day.epochDay.toString(),
        field(day.sleepMinutes), field(day.awakeMinutes), field(day.remMinutes), field(day.lightMinutes), field(day.deepMinutes),
        field(day.restingBpm), field(day.activeKcal), field(day.distanceMetres),
        field(day.skinDelta100), field(day.skinNightsNeeded),
        field(day.bedMinutes), field(day.bedStartMinute), field(day.bedEndMinute),
        workouts(day.includedWorkouts),
        day.walkedUntil?.toString() ?: NO_VALUE,
        field(day.cardioLoad),
        field(day.restingBaselineBpm),
    ).joinToString(" ")

    /** Null unless [line] is a well-formed `PUT_DAY`: a day number, and every value missing or within what a day can hold. */
    fun parse(line: String): DaySummary? {
        val fields = line.trim().split(' ').filter { it.isNotEmpty() }
        if (fields.size < FIELDS || fields[0] != PUT_DAY) return null
        val epochDay = fields[1].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val values = fields.subList(2, FIELDS).mapIndexed { index, text ->
            if (text == NO_VALUE) null else text.toIntOrNull()?.takeIf { it in 0..LIMITS[index] } ?: return null
        }
        val skin = if (fields.size >= FIELDS + SKIN_FIELDS) {
            val delta = optional(fields[FIELDS], -MAX_SKIN_DELTA100..MAX_SKIN_DELTA100) ?: return null
            val needed = optional(fields[FIELDS + 1], 0..MAX_SKIN_NIGHTS_NEEDED) ?: return null
            delta to needed
        } else {
            Optional(null) to Optional(null)
        }
        // The bed fields follow the skin ones; a line from an older phone ends before them.
        val bed = if (fields.size >= FIELDS + SKIN_FIELDS + BED_FIELDS) {
            val span = optional(fields[FIELDS + SKIN_FIELDS], 0..MAX_MINUTES) ?: return null
            val start = optional(fields[FIELDS + SKIN_FIELDS + 1], 0..MAX_MINUTE_OF_DAY) ?: return null
            val end = optional(fields[FIELDS + SKIN_FIELDS + 2], 0..MAX_MINUTE_OF_DAY) ?: return null
            listOf(span.value, start.value, end.value)
        } else {
            listOf(null, null, null)
        }
        val included = fields.getOrNull(FIELDS + SKIN_FIELDS + BED_FIELDS)?.takeIf { it != NO_VALUE }?.let { text ->
            if (text == NO_WORKOUTS) return@let emptyList()
            val starts = text.split(',')
            if (starts.size > MAX_INCLUDED_WORKOUTS) return null
            starts.map { start -> start.toLongOrNull(RADIX)?.takeIf { it >= 0 } ?: return null }
        }
        val walked = fields.getOrNull(FIELDS + SKIN_FIELDS + BED_FIELDS + 1)?.takeIf { it != NO_VALUE }?.let { text ->
            text.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        }
        val load = fields.getOrNull(FIELDS + SKIN_FIELDS + BED_FIELDS + 2)?.let { optional(it, 0..MAX_CARDIO_LOAD) ?: return null }
        val baseline = fields.getOrNull(FIELDS + SKIN_FIELDS + BED_FIELDS + 3)?.let { optional(it, 0..MAX_BPM_BASELINE) ?: return null }
        return DaySummary(
            epochDay, values[0], values[1], values[2], values[3], values[4], values[5], values[6], values[7],
            skinDelta100 = skin.first.value, skinNightsNeeded = skin.second.value,
            bedMinutes = bed[0], bedStartMinute = bed[1], bedEndMinute = bed[2],
            includedWorkouts = included,
            walkedUntil = walked,
            cardioLoad = load?.value,
            restingBaselineBpm = baseline?.value,
        )
    }

    private fun workouts(starts: List<Long>?): String = when {
        starts == null || starts.size > MAX_INCLUDED_WORKOUTS -> NO_VALUE
        starts.isEmpty() -> NO_WORKOUTS
        else -> starts.joinToString(",") { it.toString(RADIX) }
    }

    private fun field(value: Int?): String = value?.toString() ?: NO_VALUE

    /** A value that may be missing; null for a field that is neither missing nor in [range]. */
    private fun optional(text: String, range: IntRange): Optional? =
        if (text == NO_VALUE) Optional(null) else text.toIntOrNull()?.takeIf { it in range }?.let(::Optional)

    private class Optional(val value: Int?)
}
