package tech.mmarca.openwatch.wearlink

import java.util.Base64

/**
 * The fasting plan the watch shows, and what the wearer does with its timer. Only a watch whose
 * hello reply announced [CAP] is asked; added without a version bump, so an older peer on either
 * side sees nothing of it.
 *
 * - `FAST_PLAN <part> <parts> <kind> <payload>` → `FAST_OK`: the phone's plan in [planParts],
 *   which the watch takes together on its last part, replacing the one before. `kind` is `L`
 *   (the label, base64url), `W` (windows `start:end,...`), `M` (meal reminders), `D` (drink
 *   reminders) or `A` ([Plan.absorbedMillis]), times in epoch milliseconds, `-` for an empty
 *   label. A plan with no window and no reminder clears the timer.
 * - `FAST_EVENTS` → one `FE <id> <S|B|X> <atMillis>` per event the watch still keeps (a fast
 *   started, broken off, or the timer stopped), then `END <count> 0`.
 * - `FAST_ACK <id,...>` → `END 0 0`: the phone has these, the watch forgets them. The watch keeps
 *   an event until then, so a lost answer only sends it again.
 */
object WearLinkFasting {
    /** The capability a watch announces when it shows the fasting timer. */
    const val CAP: String = "fa"

    const val PLAN: String = "FAST_PLAN"
    const val OK: String = "FAST_OK"
    const val EVENTS: String = "FAST_EVENTS"
    const val ACK: String = "FAST_ACK"
    const val EVENT: String = "FE"

    const val MAX_WINDOWS: Int = 14
    const val MAX_LABEL_CHARS: Int = 32
    const val MAX_MEALS: Int = 64
    const val MAX_DRINKS: Int = 128

    /** Events the watch keeps for the phone; the oldest goes first. */
    const val MAX_EVENTS: Int = 32

    /** Ids in one `FAST_ACK`, so the line stays under [WearLinkProtocol.MAX_LINE_LENGTH]. */
    const val ACK_PER_LINE: Int = 7

    private const val MAX_WINDOW_MILLIS = 48L * 60 * 60 * 1000
    private const val MAX_TIME = 8_640_000_000_000L
    private const val WINDOWS_PER_PART = 12
    private const val TIMES_PER_PART = 30
    private const val MAX_PARTS = 16
    private const val EMPTY_PAYLOAD = "-"
    private val ID = Regex("[A-Za-z0-9_-]{1,64}")

    /** One fast, from [startMillis] to [endMillis]. */
    data class Window(val startMillis: Long, val endMillis: Long) {
        val isValid: Boolean
            get() = startMillis in 1..MAX_TIME && endMillis in 1..MAX_TIME && endMillis - startMillis in 1..MAX_WINDOW_MILLIS

        val lengthMillis: Long get() = endMillis - startMillis
    }

    data class Plan(
        val windows: List<Window> = emptyList(),
        val label: String = "",
        val mealMillis: List<Long> = emptyList(),
        val drinkMillis: List<Long> = emptyList(),
        /**
         * The plan's author knew of every action up to this time (the watch's clock): the watch lays
         * only its later ones over the plan. 0 for none.
         */
        val absorbedMillis: Long = 0,
    ) {
        val isEmpty: Boolean get() = windows.isEmpty() && mealMillis.isEmpty() && drinkMillis.isEmpty()

        /** Only what may cross: windows by start without overlaps, times sorted and once each, within the bounds. */
        fun valid(): Plan {
            val kept = mutableListOf<Window>()
            for (window in windows.filter { it.isValid }.sortedBy { it.startMillis }) {
                if (kept.size == MAX_WINDOWS) break
                if (kept.isEmpty() || window.startMillis >= kept.last().endMillis) kept += window
            }
            val plan = Plan(
                kept,
                label.filterNot { it.isISOControl() }.trim().take(MAX_LABEL_CHARS).dropLastHalfPair(),
                mealMillis.times(MAX_MEALS),
                drinkMillis.times(MAX_DRINKS),
                absorbedMillis.takeIf { it in 1..MAX_TIME } ?: 0,
            )
            return if (plan.isEmpty) Plan(absorbedMillis = plan.absorbedMillis) else plan
        }

        private fun String.dropLastHalfPair() = if (lastOrNull()?.isHighSurrogate() == true) dropLast(1) else this

        private fun List<Long>.times(max: Int) = filter { it in 1..MAX_TIME }.distinct().sorted().take(max)
    }

    /** What the wearer did: [START] a fast now, [BREAK] the running one early, [STOP] the timer. */
    enum class Action(val code: String) {
        START("S"),
        BREAK("B"),
        STOP("X"),
        ;

        companion object {
            fun fromCode(code: String): Action? = entries.firstOrNull { it.code == code }
        }
    }

    /** One such action at [atMillis] (the watch's clock); the watch chooses [id] once. */
    data class Event(val id: String, val action: Action, val atMillis: Long) {
        val isValid: Boolean get() = ID.matches(id) && atMillis in 1..MAX_TIME
    }

    /** The phone's requests. */
    sealed class Request {
        data class PlanPart(val part: Int, val parts: Int, val kind: Char, val payload: String) : Request()
        data object Events : Request()
        data class Ack(val ids: List<String>) : Request()
    }

    /** [plan] as the lines that carry it, the label first. */
    fun planParts(plan: Plan): List<Request.PlanPart> {
        val valid = plan.valid()
        val payloads = ArrayList<Pair<Char, String>>()
        payloads += 'L' to if (valid.label.isEmpty()) {
            EMPTY_PAYLOAD
        } else {
            Base64.getUrlEncoder().withoutPadding().encodeToString(valid.label.toByteArray(Charsets.UTF_8))
        }
        if (valid.absorbedMillis > 0) payloads += 'A' to valid.absorbedMillis.toString()
        valid.windows.chunked(WINDOWS_PER_PART).forEach { chunk -> payloads += 'W' to chunk.joinToString(",") { "${it.startMillis}:${it.endMillis}" } }
        valid.mealMillis.chunked(TIMES_PER_PART).forEach { payloads += 'M' to it.joinToString(",") }
        valid.drinkMillis.chunked(TIMES_PER_PART).forEach { payloads += 'D' to it.joinToString(",") }
        return payloads.mapIndexed { index, (kind, payload) -> Request.PlanPart(index, payloads.size, kind, payload) }
    }

    /** Puts a plan together from its parts, in order; part 0 starts over. */
    class PlanAssembler {
        private var next = 0
        private var label = ""
        private val windows = ArrayList<Window>()
        private val meals = ArrayList<Long>()
        private val drinks = ArrayList<Long>()
        private var absorbed = 0L

        /** What [part] did: refused (out of order or unreadable), kept, or the whole plan on the last one. */
        sealed class Step {
            data object Refused : Step()
            data object More : Step()
            data class Done(val plan: Plan) : Step()
        }

        fun add(part: Request.PlanPart): Step {
            if (part.part == 0) reset()
            if (part.part != next || !read(part)) {
                reset()
                return Step.Refused
            }
            next++
            if (next < part.parts) return Step.More
            val plan = Plan(windows.toList(), label, meals.toList(), drinks.toList(), absorbed).valid()
            reset()
            return Step.Done(plan)
        }

        private fun read(part: Request.PlanPart): Boolean {
            if (part.payload == EMPTY_PAYLOAD) return part.kind == 'L'
            val fields = part.payload.split(',')
            return when (part.kind) {
                'A' -> part.payload.toLongOrNull()?.also { absorbed = it } != null
                'L' -> runCatching { label = String(Base64.getUrlDecoder().decode(part.payload), Charsets.UTF_8) }.isSuccess
                'W' -> fields.all { field ->
                    val times = field.split(':').mapNotNull(String::toLongOrNull)
                    if (times.size == 2 && windows.size < MAX_WINDOWS) windows.add(Window(times[0], times[1])) else false
                }
                'M' -> fields.all { field -> field.toLongOrNull()?.let { meals.size < MAX_MEALS && meals.add(it) } == true }
                'D' -> fields.all { field -> field.toLongOrNull()?.let { drinks.size < MAX_DRINKS && drinks.add(it) } == true }
                else -> false
            }
        }

        private fun reset() {
            next = 0
            label = ""
            windows.clear()
            meals.clear()
            drinks.clear()
            absorbed = 0
        }
    }

    fun format(request: Request): String = when (request) {
        is Request.PlanPart -> "$PLAN ${request.part} ${request.parts} ${request.kind} ${request.payload}"
        Request.Events -> EVENTS
        is Request.Ack -> "$ACK ${request.ids.joinToString(",")}"
    }

    /** Null unless [line] is a well-formed request of this file. */
    fun parse(line: String): Request? {
        val fields = line.trim().split(' ').filter { it.isNotEmpty() }
        return when (fields.firstOrNull()) {
            PLAN -> parsePart(fields)
            EVENTS -> Request.Events.takeIf { fields.size == 1 }
            ACK -> fields.getOrNull(1)?.split(',')
                ?.takeIf { ids -> fields.size == 2 && ids.size <= ACK_PER_LINE && ids.all(ID::matches) }
                ?.let(Request::Ack)
            else -> null
        }
    }

    private fun parsePart(fields: List<String>): Request.PlanPart? {
        if (fields.size != 5 || fields[3].length != 1) return null
        val part = fields[1].toIntOrNull() ?: return null
        val parts = fields[2].toIntOrNull() ?: return null
        if (parts !in 1..MAX_PARTS || part !in 0 until parts) return null
        return Request.PlanPart(part, parts, fields[3][0], fields[4])
    }

    fun formatEvent(event: Event): String = "$EVENT ${event.id} ${event.action.code} ${event.atMillis}"

    /** Null unless [line] is a well-formed `FE` line. */
    fun parseEvent(line: String): Event? {
        val fields = line.trim().split(' ').filter { it.isNotEmpty() }
        if (fields.size < 4 || fields[0] != EVENT) return null
        val action = Action.fromCode(fields[2]) ?: return null
        val at = fields[3].toLongOrNull() ?: return null
        return Event(fields[1], action, at).takeIf { it.isValid }
    }
}
