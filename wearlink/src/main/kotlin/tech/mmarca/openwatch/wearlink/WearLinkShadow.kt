package tech.mmarca.openwatch.wearlink

import java.util.Base64
import tech.mmarca.healthcalculations.insights.ShadowReference

/**
 * The reference of a shadow training, handed to the watch before the `start` of the workout that runs against it, only
 * to a watch that announced [CAPABILITY].
 *
 * - `WO_SHADOW <session> <part> <parts> <kind> <payload>` → `SH_OK`: `kind` `H` is
 *   `distance,duration,percent,seconds,label` (the label base64url, `-` for none); the columns are `D` (distances),
 *   `T` (elapsed seconds), `B` (heart rates), `P` (watts), `A` and `O` (the route's latitudes and longitudes,
 *   microdegrees), each a comma list of the first value and then the differences, a long column over several parts in
 *   order. The watch takes them together on the last part and keeps them in memory for that session alone.
 */
object WearLinkShadow {
    const val CAPABILITY: String = "sh"
    const val REQUEST: String = "WO_SHADOW"
    const val OK: String = "SH_OK"

    const val MAX_PARTS: Int = 64
    const val MAX_POINTS: Int = 200
    const val MAX_ROUTE_POINTS: Int = 400
    private const val HEADER = "H"
    private const val NONE = "-"

    data class Part(val sessionId: String, val part: Int, val parts: Int, val kind: String, val payload: String)

    /** [reference] as the parts that carry it, the header first. */
    fun parts(sessionId: String, reference: ShadowReference): List<Part> {
        val label = reference.label.take(MAX_LABEL_CHARS)
        // What a line has left beside its own words: the session id is as long as the app made it.
        val budget = WearLinkProtocol.MAX_LINE_LENGTH - 1 - format(Part(sessionId, MAX_PARTS, MAX_PARTS, HEADER, "")).length
        val numbers = listOf(
            reference.distanceMeters, reference.durationSeconds, reference.targetImprovementPercent, reference.targetImprovementSeconds,
        ).joinToString(",")
        // Beside a very long session id the label is left out rather than the line overrun.
        val named = if (label.isEmpty()) NONE else encode(label).takeIf { numbers.length + 1 + it.length <= budget } ?: NONE
        val header = "$numbers,$named"
        val payloads = listOf(HEADER to header) + listOf(
            "D" to reference.pointDistanceMeters,
            "T" to reference.pointElapsedSeconds,
            "B" to reference.pointHeartRateBpm,
            "P" to reference.pointPowerWatts,
            "A" to reference.routeLatMicro,
            "O" to reference.routeLonMicro,
        ).flatMap { (kind, values) -> chunks(values, budget).map { kind to it } }
        return payloads.mapIndexed { index, (kind, payload) -> Part(sessionId, index, payloads.size, kind, payload) }
    }

    fun format(part: Part): String = "$REQUEST ${encode(part.sessionId)} ${part.part} ${part.parts} ${part.kind} ${part.payload}"

    /** Null unless [line] is a well-formed part. */
    fun parse(line: String): Part? {
        val fields = line.trim().split(' ')
        if (fields.size != 6 || fields[0] != REQUEST) return null
        val session = decode(fields[1])?.takeIf { it.isNotBlank() && it.length <= WearLinkWorkoutControl.MAX_SESSION_LENGTH } ?: return null
        val parts = fields[3].toIntOrNull()?.takeIf { it in 1..MAX_PARTS } ?: return null
        val part = fields[2].toIntOrNull()?.takeIf { it in 0 until parts } ?: return null
        return Part(session, part, parts, fields[4], fields[5])
    }

    /** Puts the parts of one reference together; a new part 0 starts over, a part out of order drops what was held. */
    class Assembler {
        private val held = mutableListOf<Part>()

        /** False for a part that does not follow, or a last part that leaves no usable reference. */
        fun take(part: Part, done: (sessionId: String, ShadowReference) -> Unit): Boolean {
            if (part.part == 0) held.clear()
            val first = held.firstOrNull()
            if (part.part != held.size || (first != null && (first.sessionId != part.sessionId || first.parts != part.parts))) {
                held.clear()
                return false
            }
            held += part
            if (held.size < part.parts) return true
            val reference = referenceOf(held)
            held.clear()
            done(part.sessionId, reference ?: return false)
            return true
        }
    }

    private fun referenceOf(parts: List<Part>): ShadowReference? {
        val header = parts.first().takeIf { it.kind == HEADER }?.payload?.split(',')?.takeIf { it.size == 5 } ?: return null
        val numbers = header.take(4).map { it.toIntOrNull()?.takeIf { v -> v >= 0 } ?: return null }
        val label = if (header[4] == NONE) "" else decode(header[4])?.take(MAX_LABEL_CHARS) ?: return null
        fun column(kind: String, max: Int): List<Int>? {
            var value = 0
            var first = true
            val values = parts.filter { it.kind == kind }.flatMap { it.payload.split(',') }.map {
                val step = it.toIntOrNull() ?: return null
                value = if (first) step else value + step
                first = false
                value
            }
            return values.takeIf { it.size <= max }
        }
        return ShadowReference(
            distanceMeters = numbers[0],
            durationSeconds = numbers[1],
            targetImprovementPercent = numbers[2].coerceAtMost(MAX_PERCENT),
            targetImprovementSeconds = numbers[3],
            label = label,
            pointDistanceMeters = column("D", MAX_POINTS) ?: return null,
            pointElapsedSeconds = column("T", MAX_POINTS) ?: return null,
            pointHeartRateBpm = column("B", MAX_POINTS) ?: return null,
            pointPowerWatts = column("P", MAX_POINTS) ?: return null,
            routeLatMicro = column("A", MAX_ROUTE_POINTS) ?: return null,
            routeLonMicro = column("O", MAX_ROUTE_POINTS) ?: return null,
        ).takeIf { it.isUsable && it.targetSeconds > 0 }
    }

    private fun chunks(values: List<Int>, budget: Int): List<String> {
        val result = mutableListOf<String>()
        var line = StringBuilder()
        var previous = 0
        for ((index, value) in values.withIndex()) {
            val text = (if (index == 0) value else value - previous).toString()
            previous = value
            if (line.isNotEmpty() && line.length + 1 + text.length > budget) {
                result += line.toString()
                line = StringBuilder()
            }
            if (line.isNotEmpty()) line.append(',')
            line.append(text)
        }
        if (line.isNotEmpty()) result += line.toString()
        return result
    }

    private const val MAX_LABEL_CHARS = 24
    private const val MAX_PERCENT = 50

    private fun encode(text: String): String = Base64.getUrlEncoder().withoutPadding().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun decode(field: String): String? =
        runCatching { String(Base64.getUrlDecoder().decode(field), Charsets.UTF_8) }.getOrNull()
}
