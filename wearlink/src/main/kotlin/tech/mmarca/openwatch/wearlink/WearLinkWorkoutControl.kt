package tech.mmarca.openwatch.wearlink

import java.util.Base64
import tech.mmarca.healthcalculations.insights.ShadowReference

/**
 * A workout the phone has the watch record for an app (OpenLink's `RECORD` mode): the phone
 * starts, pauses, resumes and stops it, and asks its state, which is how it learns of a press on
 * the watch, since the watch never speaks first. Only a watch announcing [CAPABILITY] serves it.
 *
 * - `WO_CTL <command> <session> [<exerciseType>|<knownPhase>]` → one `WS` line. The command is `start`
 *   (with the Health Connect exercise type, and the wearer's goal as the watch names it where the watch announced
 *   [CAPABILITY_GOAL]), `pause`, `resume`, `stop`, `state`, or `watch` (with the
 *   phase the phone knows: the watch answers once the phase differs, or after [MAX_WATCH_SECONDS]);
 *   the session is the app's id, as base64url of its UTF-8, so it holds no space.
 *   Two more, each only to a watch that announced its capability: `live` ([CAPABILITY_LIVE]), answered with a
 *   `WL` line ([Live]) or, for a session the watch holds no workout for, a `WS` line; and `lap` ([CAPABILITY_NEXT]),
 *   which goes to the next step of a running plan, or else marks a lap, answered with a `WS` line.
 *   A `start` may end with the wearer's profile for that one workout ([WearLinkStartProfile], `p<maxHr>:<bounds>:<m|i>`,
 *   after the goal if there is one), only to a watch that announced [CAPABILITY_PROFILE]; the watch uses it for the
 *   workout's zones and units and neither keeps it nor changes its own settings.
 *   And `fix` ([CAPABILITY_PHONE_GPS]): positions of the phone for a workout that runs, so the watch can leave its own
 *   GPS off ([PhoneFix]; `WO_CTL fix <session> <ageMs>,<latE6>,<lonE6>,<accuracyDm|->,<altitudeDm|->,<speedCmS|->[;…]`,
 *   at most [MAX_FIXES], oldest first), answered with a `WS` line. The age is how long before sending the phone heard the
 *   position, so the two clocks need not agree. A watch that hears none for a while goes back to its own GPS.
 *   Positions are never logged.
 * - `WL <session> <elapsedS> <hr|-> <zone|-> <distM|-> <speedDmS|-> <altM|-> <stepIdx|-> <stepRemain|-> <lapCount|->`:
 *   the figures of a running workout now ([Live]): the seconds without pauses, the heart rate, its zone (1 is the
 *   lowest), the distance in metres, the speed in decimetres a second, the altitude in metres, the plan's step from 0
 *   and what is left of it (metres or seconds, as the step counts), and the laps marked. `-` for what the watch lacks.
 *   No pace goes on the wire: the phone works it out of the speed. Held in memory on both ends, never stored.
 * - `WS <session|-> <phase> <atMillis> <reason|-> [<zoneSeconds> <zoneBounds> <trimp> <recovery1> <recovery2>]`:
 *   the phase of that session's workout on the watch, and since when by the watch's clock. `none`:
 *   the watch holds no workout for it. A `stopped` one carries its [Summary]: the seconds in each
 *   heart rate zone and each zone's lowest bpm, zone 1 first, comma-separated, Banister's TRIMP in
 *   whole thousandths, and the falls one and two minutes after the stop; `-` for what it lacks.
 *
 * A shadow training's reference goes before its `start` ([WearLinkShadow]); the `live` answer of such a workout ends
 * with five more fields ([Live.shadow]): `<leadS> <leadM> <paceDeltaS/km|-> <hrDelta|-> <powerDelta|->`.
 *
 * The watch records one workout at a time: a start while another runs is `failed busy`.
 */
object WearLinkWorkoutControl {

    const val CAPABILITY: String = "wc"

    /** Announced by a watch with a GPS receiver: a workout it records can carry its route. */
    const val CAPABILITY_GPS: String = "gp"

    /**
     * Announced by a watch that takes a goal on a start; one from before it refuses a start with a fifth field,
     * so the phone sends a goal only to a watch that announced this.
     */
    const val CAPABILITY_GOAL: String = "wg"

    /**
     * Announced by a watch that takes a plan (`plan:d2000:d3000p240-299:d2000`) as a goal: one that announced only
     * [CAPABILITY_GOAL] refuses a start with a plan, so the phone sends a plan only to a watch that announced this.
     */
    const val CAPABILITY_STEPS: String = "wq"

    /** The goal's shape, a plan's included: the same as OpenLink's, which a host passes on. */
    const val GOAL_SHAPE: String = "[a-z]{1,12}(:[0-9]{1,6}){0,3}|plan(:[dt][0-9]{1,6}(p[0-9]{3}-[0-9]{3}|h[0-9]{2,3}-[0-9]{2,3})?){1,20}"

    /** Announced by a watch that answers `live` with its figures. A watch from before it answers `ERROR bad_request`. */
    const val CAPABILITY_LIVE: String = "lv"

    /** Announced by a watch that takes `lap`: the next step of a plan, or a lap marker. */
    const val CAPABILITY_NEXT: String = "nx"

    /**
     * Announced by a watch that takes the wearer's profile (maximum heart rate, zone bounds, units) on a start, for that
     * workout only: one from before it refuses a start with the extra field, so the phone sends it only to a watch that announced this.
     */
    const val CAPABILITY_PROFILE: String = "sp"

    /** Announced by a watch with a GPS receiver that takes the phone's positions (`fix`) and leaves its own GPS off meanwhile. */
    const val CAPABILITY_PHONE_GPS: String = "pg"

    /** The most positions of one `fix`: the line with the longest session stays under [WearLinkProtocol.MAX_LINE_LENGTH]. */
    const val MAX_FIXES: Int = 6

    /** A position heard longer ago than this is not sent, or taken: the watch has gone on without it. */
    const val MAX_FIX_AGE_MILLIS: Long = 30_000

    /** Whether a watch announcing [capabilities] serves [command]: `live`, `lap` and `fix` have a capability of their own. */
    fun announced(command: Command, capabilities: Set<String>): Boolean = when (command) {
        Command.LIVE -> CAPABILITY_LIVE in capabilities
        Command.LAP -> CAPABILITY_NEXT in capabilities
        Command.FIX -> CAPABILITY_PHONE_GPS in capabilities
        else -> true
    }

    /** Whether [goal] is a plan: a watch needs [CAPABILITY_STEPS] to take it. */
    fun isStepsGoal(goal: String): Boolean = goal.startsWith("plan:")

    /** The watch records the snow sports ([WorkoutSport.savesGps]); an older one refuses their start. */
    const val CAPABILITY_SNOW: String = "ws"
    const val REQUEST: String = "WO_CTL"
    const val STATE: String = "WS"
    const val LIVE_LINE: String = "WL"

    /**
     * The longest a `watch` is held: below the watch's 15-second idle timeout, and short, since the
     * link serves one request at a time and an app's pause or stop waits for the watch to end.
     */
    const val MAX_WATCH_SECONDS: Int = 5

    /** The app's id is OpenLink's: at most 128 characters. */
    const val MAX_SESSION_LENGTH: Int = 128

    private val GOAL_PATTERN = Regex(GOAL_SHAPE)

    /** Whether [goal] has a goal's shape. */
    fun isGoal(goal: String): Boolean = GOAL_PATTERN.matches(goal)

    const val REASON_BUSY: String = "busy"
    const val REASON_UNSUPPORTED: String = "unsupported"

    /** The watch took the start and no workout began: a grant is missing, or the recorder refused it. */
    const val REASON_NOT_STARTED: String = "not_started"

    /**
     * With `recording` or `paused`: the workout runs and gets no position, and the wearer has to act on the watch.
     * Gone from the next state once it gets one again. A phone from before it reads no reason there.
     */
    const val REASON_NO_GPS: String = "no_gps"
    const val REASON_STOPPED_ON_DEVICE: String = "stopped_on_device"
    const val REASON_STOPPED_BY_CLIENT: String = "stopped_by_client"

    enum class Command(val word: String) {
        START("start"), PAUSE("pause"), RESUME("resume"), STOP("stop"), STATE("state"),

        /**
         * The state, held by the watch until it differs from the phase the phone knows, or for at
         * most [MAX_WATCH_SECONDS]: so the phone asks again at once, on the same connection, and
         * learns of a press on the wrist as it happens.
         */
        WATCH("watch"),

        /** The figures now ([Live]), asked at once, never held: a request that waits would delay a pause or a stop. */
        LIVE("live"),

        /** The next step of a running plan, or a lap marker when no plan runs; answered with the state. */
        LAP("lap"),

        /** Positions of the phone for the running workout ([PhoneFix]); answered with the state. */
        FIX("fix");

        companion object {
            fun fromWord(word: String): Command? = entries.firstOrNull { it.word == word }
        }
    }

    enum class Phase(val word: String) {
        RECORDING("recording"), PAUSED("paused"), STOPPED("stopped"), FAILED("failed"), NONE("none");

        val isOver: Boolean get() = this == STOPPED || this == FAILED || this == NONE

        companion object {
            fun fromWord(word: String): Phase? = entries.firstOrNull { it.word == word }
        }
    }

    /** [exerciseType] is read for [Command.START] only, [known] (the phase the phone was last told) for [Command.WATCH] only. */
    data class Control(val command: Command, val sessionId: String, val exerciseType: Int = 0, val known: Phase? = null, val goal: String? = null, val profile: WearLinkStartProfile? = null,
        /** A start only: the reference to run against, sent in its own lines before it ([WearLinkShadow]). */
        val shadow: ShadowReference? = null,
        /** A `fix` only: the phone's positions. */
        val fixes: List<PhoneFix> = emptyList())

    data class State(val sessionId: String?, val phase: Phase, val atMillis: Long, val reason: String? = null, val summary: Summary? = null)

    /**
     * What the watch measures of a running workout now, in the units of the wire. Every part but the first two optional;
     * a value outside its bound is not sent ([formatLive]) and refused on reading ([parseLive]).
     */
    data class Live(
        val sessionId: String,
        val elapsedSeconds: Int,
        val heartRateBpm: Int? = null,
        /** 1 for the lowest zone of the watch's bounds; null below it or without bounds. */
        val zone: Int? = null,
        val distanceMetres: Int? = null,
        /** Decimetres a second: 25 is 2.5 m/s. */
        val speedDecimetresPerSecond: Int? = null,
        val altitudeMetres: Int? = null,
        val stepIndex: Int? = null,
        val stepRemaining: Int? = null,
        val lapCount: Int? = null,
        /** A shadow training only. */
        val shadow: Shadow? = null,
    )

    /** Where the wearer stands against the shadow: each figure the wearer's minus the shadow's; seconds and metres ahead are positive. */
    data class Shadow(
        val leadSeconds: Int,
        val leadMetres: Int,
        val paceDeltaSecPerKm: Int? = null,
        val heartRateDeltaBpm: Int? = null,
        val powerDeltaWatts: Int? = null,
    )

    /** The answer to `live`: the figures, or the state (`none`) when the watch has no workout of that session. */
    sealed class LiveAnswer {
        data class Figures(val live: Live) : LiveAnswer()
        data class Unavailable(val state: State) : LiveAnswer()
    }

    private val MAX_ELAPSED_SECONDS = (WearLinkWorkoutLines.MAX_DURATION_MILLIS / 1000).toInt()
    private val ELAPSED_RANGE = 0..MAX_ELAPSED_SECONDS
    private val HEART_RATE_RANGE = 1..300
    private val ZONE_RANGE = 1..9
    private val DISTANCE_RANGE = 0..2_000_000
    private val SPEED_RANGE = 0..1_000
    private val ALTITUDE_RANGE = -500..10_000
    private val STEP_INDEX_RANGE = 0..99
    private val STEP_REMAINING_RANGE = 0..1_000_000
    private val LAP_RANGE = 0..9_999

    /** One position of the phone, as `fix` carries it. [ageMillis] counts back from the moment it was sent. */
    data class PhoneFix(
        val ageMillis: Long,
        val latitude: Double,
        val longitude: Double,
        val accuracyMetres: Double? = null,
        val altitudeMetres: Double? = null,
        val speedMetresPerSecond: Double? = null,
    ) {
        val isValid: Boolean
            get() = ageMillis in 0..MAX_FIX_AGE_MILLIS && latitude in -90.0..90.0 && longitude in -180.0..180.0

        /** Without the position: it must not reach a log through a stray `toString`. */
        override fun toString(): String = "PhoneFix(ageMillis=$ageMillis)"
    }

    /** What a stopped workout gives beyond its Health Connect session, as OpenLink's workout summary takes it. Every part optional. */
    data class Summary(
        val zoneSeconds: List<Int> = emptyList(),
        val zoneLowerBoundsBpm: List<Int> = emptyList(),
        val trimp: Double? = null,
        val recovery1MinBpm: Int? = null,
        val recovery2MinBpm: Int? = null,
    )

    fun formatControl(control: Control): String {
        val head = "$REQUEST ${control.command.word} ${encode(control.sessionId)}"
        return when (control.command) {
            Command.START -> "$head ${control.exerciseType}" + (control.goal?.let { " $it" } ?: "") +
                (control.profile?.takeUnless { it.isEmpty }?.let { " ${it.format()}" } ?: "")
            Command.WATCH -> "$head ${(control.known ?: Phase.NONE).word}"
            Command.FIX -> "$head ${control.fixes.filter { it.isValid }.takeLast(MAX_FIXES).joinToString(";", transform = ::formatFix)}"
            else -> head
        }
    }

    /** Null unless [line] is a well-formed control with a session of at most [MAX_SESSION_LENGTH]. */
    fun parseControl(line: String): Control? {
        val fields = line.trim().split(' ')
        if (fields.size !in 3..6 || fields[0] != REQUEST) return null
        val command = Command.fromWord(fields[1]) ?: return null
        val session = decode(fields[2]) ?: return null
        if (fields.size == 6 && command != Command.START) return null
        if (command == Command.START) {
            val type = fields.getOrNull(3)?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
            // The goal, if any, then the profile, if any: `start <type> [goal] [profile]`.
            val rest = fields.drop(4)
            val profileField = rest.lastOrNull()?.takeIf { WearLinkStartProfile.looksLike(it) }
            val goalFields = if (profileField != null) rest.dropLast(1) else rest
            if (goalFields.size > 1) return null
            val goal = goalFields.firstOrNull()?.also { if (!GOAL_PATTERN.matches(it)) return null }
            val profile = profileField?.let { WearLinkStartProfile.parse(it) ?: return null }
            return Control(command, session, type, goal = goal, profile = profile)
        }
        if (command == Command.WATCH) {
            val known = fields.getOrNull(3)?.let(Phase::fromWord) ?: return null
            return Control(command, session, known = known)
        }
        if (command == Command.FIX) {
            val parts = fields.getOrNull(3)?.takeIf { fields.size == 4 }?.split(';') ?: return null
            if (parts.size > MAX_FIXES) return null
            return Control(command, session, fixes = parts.map { parseFix(it) ?: return null })
        }
        return if (fields.size == 3) Control(command, session) else null
    }

    private fun formatFix(fix: PhoneFix): String {
        // A figure out of bounds is left out, so the line's length stays bounded.
        fun scaled(value: Double?, factor: Double): String =
            value?.takeIf { it.isFinite() && it > -MAX_FIGURE && it < MAX_FIGURE }?.let { Math.round(it * factor).toString() } ?: NONE
        return "${fix.ageMillis},${Math.round(fix.latitude * MICRO)},${Math.round(fix.longitude * MICRO)}," +
            "${scaled(fix.accuracyMetres, DECI)},${scaled(fix.altitudeMetres, DECI)},${scaled(fix.speedMetresPerSecond, CENTI)}"
    }

    private fun parseFix(text: String): PhoneFix? {
        val fields = text.split(',')
        if (fields.size != 6) return null
        fun scaled(field: String, factor: Double): Optional<Double>? = optional(field) { it.toLongOrNull()?.let { v -> v / factor } }
        return PhoneFix(
            ageMillis = fields[0].toLongOrNull() ?: return null,
            latitude = (fields[1].toLongOrNull() ?: return null) / MICRO,
            longitude = (fields[2].toLongOrNull() ?: return null) / MICRO,
            accuracyMetres = (scaled(fields[3], DECI) ?: return null).value?.takeIf { it >= 0 },
            altitudeMetres = (scaled(fields[4], DECI) ?: return null).value,
            speedMetresPerSecond = (scaled(fields[5], CENTI) ?: return null).value?.takeIf { it >= 0 },
        ).takeIf { it.isValid }
    }

    fun formatState(state: State): String {
        val head = "$STATE ${state.sessionId?.let(::encode) ?: NONE} ${state.phase.word} ${state.atMillis} ${state.reason ?: NONE}"
        val summary = state.summary ?: return head
        return "$head ${list(summary.zoneSeconds)} ${list(summary.zoneLowerBoundsBpm)} " +
            "${summary.trimp?.let { Math.round(it * THOUSAND) } ?: NONE} ${summary.recovery1MinBpm ?: NONE} ${summary.recovery2MinBpm ?: NONE}"
    }

    fun parseState(line: String): State? {
        val fields = line.trim().split(' ')
        if ((fields.size != 5 && fields.size != 10) || fields[0] != STATE) return null
        val session = if (fields[1] == "-") null else decode(fields[1]) ?: return null
        val phase = Phase.fromWord(fields[2]) ?: return null
        val at = fields[3].toLongOrNull()?.takeIf { it >= 0 } ?: return null
        val reason = fields[4].takeIf { it != "-" }?.takeIf { word -> word.all { it.isLetterOrDigit() || it == '_' } }
        if (fields[4] != "-" && reason == null) return null
        val summary = if (fields.size == 10) parseSummary(fields.subList(5, 10)) ?: return null else null
        return State(session, phase, at, reason, summary)
    }

    fun formatLive(live: Live): String {
        fun field(value: Int?, range: IntRange): String = value?.takeIf { it in range }?.toString() ?: NONE
        return "$LIVE_LINE ${encode(live.sessionId)} ${live.elapsedSeconds.coerceIn(ELAPSED_RANGE)} " +
            "${field(live.heartRateBpm, HEART_RATE_RANGE)} ${field(live.zone, ZONE_RANGE)} ${field(live.distanceMetres, DISTANCE_RANGE)} " +
            "${field(live.speedDecimetresPerSecond, SPEED_RANGE)} ${field(live.altitudeMetres, ALTITUDE_RANGE)} " +
            "${field(live.stepIndex, STEP_INDEX_RANGE)} ${field(live.stepRemaining, STEP_REMAINING_RANGE)} ${field(live.lapCount, LAP_RANGE)}" +
            (live.shadow?.let { s ->
                " ${s.leadSeconds.coerceIn(-SHADOW_LIMIT, SHADOW_LIMIT)} ${s.leadMetres.coerceIn(-SHADOW_LIMIT, SHADOW_LIMIT)} " +
                    "${field(s.paceDeltaSecPerKm, SHADOW_RANGE)} ${field(s.heartRateDeltaBpm, SHADOW_RANGE)} ${field(s.powerDeltaWatts, SHADOW_RANGE)}"
            } ?: "")
    }

    /** Null unless [line] is a `WL` line of ten single-space separated fields, or fifteen with a shadow, each in its bound or `-`. */
    fun parseLive(line: String): Live? {
        val fields = line.trim().split(' ')
        if ((fields.size != LIVE_FIELDS && fields.size != LIVE_FIELDS + SHADOW_FIELDS) || fields[0] != LIVE_LINE) return null
        val session = decode(fields[1]) ?: return null
        val elapsed = fields[2].toIntOrNull()?.takeIf { it in ELAPSED_RANGE && fields[2] == it.toString() } ?: return null
        fun bounded(index: Int, range: IntRange): Optional<Int>? =
            optional(fields[index]) { it.toIntOrNull()?.takeIf { v -> v in range && it == v.toString() } }
        val shadow = if (fields.size == LIVE_FIELDS) null else Shadow(
            bounded(11, SHADOW_RANGE)?.value ?: return null,
            bounded(12, SHADOW_RANGE)?.value ?: return null,
            (bounded(13, SHADOW_RANGE) ?: return null).value,
            (bounded(14, SHADOW_RANGE) ?: return null).value,
            (bounded(15, SHADOW_RANGE) ?: return null).value,
        )
        return Live(
            session, elapsed,
            (bounded(3, HEART_RATE_RANGE) ?: return null).value,
            (bounded(4, ZONE_RANGE) ?: return null).value,
            (bounded(5, DISTANCE_RANGE) ?: return null).value,
            (bounded(6, SPEED_RANGE) ?: return null).value,
            (bounded(7, ALTITUDE_RANGE) ?: return null).value,
            (bounded(8, STEP_INDEX_RANGE) ?: return null).value,
            (bounded(9, STEP_REMAINING_RANGE) ?: return null).value,
            (bounded(10, LAP_RANGE) ?: return null).value,
            shadow,
        )
    }

    fun formatAnswer(answer: LiveAnswer): String = when (answer) {
        is LiveAnswer.Figures -> formatLive(answer.live)
        is LiveAnswer.Unavailable -> formatState(answer.state)
    }

    /** A `WL` or a `WS` line, as the answer to `live`; null for anything else. */
    fun parseAnswer(line: String): LiveAnswer? =
        if (line.startsWith("$LIVE_LINE ")) parseLive(line)?.let { LiveAnswer.Figures(it) } else parseState(line)?.let { LiveAnswer.Unavailable(it) }

    private fun parseSummary(fields: List<String>): Summary? {
        val zones = numbers(fields[0]) ?: return null
        val bounds = numbers(fields[1]) ?: return null
        val trimp = optional(fields[2]) { it.toLongOrNull()?.takeIf { v -> v >= 0 }?.let { v -> v / THOUSAND } } ?: return null
        val one = optional(fields[3]) { it.toIntOrNull() } ?: return null
        val two = optional(fields[4]) { it.toIntOrNull() } ?: return null
        return Summary(zones, bounds, trimp.value, one.value, two.value)
    }

    /** A present value, or [NONE]'s absence; null for a field that is neither. */
    private class Optional<T>(val value: T?)

    private fun <T> optional(field: String, parse: (String) -> T?): Optional<T>? =
        if (field == NONE) Optional(null) else parse(field)?.let { Optional(it) }

    private fun numbers(field: String): List<Int>? =
        if (field == NONE) emptyList() else field.split(',').map { it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: return null }

    private fun list(values: List<Int>): String = if (values.isEmpty()) NONE else values.joinToString(",")

    private const val LIVE_FIELDS = 11
    private const val SHADOW_FIELDS = 5
    private const val SHADOW_LIMIT = 1_000_000
    private val SHADOW_RANGE = -SHADOW_LIMIT..SHADOW_LIMIT
    private const val NONE = "-"
    private const val THOUSAND = 1000.0
    private const val MICRO = 1_000_000.0
    private const val DECI = 10.0
    private const val CENTI = 100.0
    private const val MAX_FIGURE = 100_000.0

    private fun encode(session: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(session.toByteArray(Charsets.UTF_8))

    private fun decode(field: String): String? {
        val bytes = runCatching { Base64.getUrlDecoder().decode(field) }.getOrNull() ?: return null
        val session = bytes.toString(Charsets.UTF_8)
        return session.takeIf { it.isNotBlank() && it.length <= MAX_SESSION_LENGTH && encode(it) == field }
    }
}
