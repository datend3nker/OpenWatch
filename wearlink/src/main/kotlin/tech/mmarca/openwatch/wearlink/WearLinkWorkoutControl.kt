package tech.mmarca.openwatch.wearlink

import java.util.Base64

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
 * - `WS <session|-> <phase> <atMillis> <reason|-> [<zoneSeconds> <zoneBounds> <trimp> <recovery1> <recovery2>]`:
 *   the phase of that session's workout on the watch, and since when by the watch's clock. `none`:
 *   the watch holds no workout for it. A `stopped` one carries its [Summary]: the seconds in each
 *   heart rate zone and each zone's lowest bpm, zone 1 first, comma-separated, Banister's TRIMP in
 *   whole thousandths, and the falls one and two minutes after the stop; `-` for what it lacks.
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
     * Announced by a watch that takes a plan (`steps:d2000:d3000p240-299:d2000`) as a goal: one that announced only
     * [CAPABILITY_GOAL] refuses a start with a plan, so the phone sends a plan only to a watch that announced this.
     */
    const val CAPABILITY_STEPS: String = "wq"

    /** The goal's shape, a plan's included: the same as OpenLink's, which a host passes on. */
    const val GOAL_SHAPE: String = "[a-z]{1,12}(:[0-9]{1,6}){0,3}|steps(:[dt][0-9]{1,6}(p[0-9]{3}-[0-9]{3}|h[0-9]{2,3}-[0-9]{2,3})?){1,20}"

    /** Whether [goal] is a plan: a watch needs [CAPABILITY_STEPS] to take it. */
    fun isStepsGoal(goal: String): Boolean = goal.startsWith("steps:")
    const val REQUEST: String = "WO_CTL"
    const val STATE: String = "WS"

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
        WATCH("watch");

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
    data class Control(val command: Command, val sessionId: String, val exerciseType: Int = 0, val known: Phase? = null, val goal: String? = null)

    data class State(val sessionId: String?, val phase: Phase, val atMillis: Long, val reason: String? = null, val summary: Summary? = null)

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
            Command.START -> "$head ${control.exerciseType}" + (control.goal?.let { " $it" } ?: "")
            Command.WATCH -> "$head ${(control.known ?: Phase.NONE).word}"
            else -> head
        }
    }

    /** Null unless [line] is a well-formed control with a session of at most [MAX_SESSION_LENGTH]. */
    fun parseControl(line: String): Control? {
        val fields = line.trim().split(' ')
        if (fields.size !in 3..5 || fields[0] != REQUEST) return null
        val command = Command.fromWord(fields[1]) ?: return null
        val session = decode(fields[2]) ?: return null
        if (command == Command.START) {
            val type = fields.getOrNull(3)?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
            val goal = fields.getOrNull(4)?.takeIf { GOAL_PATTERN.matches(it) }
            if (fields.size == 5 && goal == null) return null
            return Control(command, session, type, goal = goal)
        }
        if (command == Command.WATCH) {
            val known = fields.getOrNull(3)?.let(Phase::fromWord) ?: return null
            return Control(command, session, known = known)
        }
        return if (fields.size == 3) Control(command, session) else null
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

    private const val NONE = "-"
    private const val THOUSAND = 1000.0

    private fun encode(session: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(session.toByteArray(Charsets.UTF_8))

    private fun decode(field: String): String? {
        val bytes = runCatching { Base64.getUrlDecoder().decode(field) }.getOrNull() ?: return null
        val session = bytes.toString(Charsets.UTF_8)
        return session.takeIf { it.isNotBlank() && it.length <= MAX_SESSION_LENGTH && encode(it) == field }
    }
}
