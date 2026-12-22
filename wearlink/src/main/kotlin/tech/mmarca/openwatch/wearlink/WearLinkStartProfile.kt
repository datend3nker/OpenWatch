package tech.mmarca.openwatch.wearlink

/**
 * What an app tells the watch about its wearer for ONE recorded workout (OpenLink's `maxHeartRateBpm`, `zoneBounds` and
 * `units` of a start): the watch uses it for that workout's zones and display and never stores it. It rides on the
 * `start` line as a trailing field, `p<maxHr|->:<b1,b2,..|->:<m|i|->`, only to a watch that announced
 * [WearLinkWorkoutControl.CAPABILITY_PROFILE]; a part the app did not give is `-`.
 *
 * Every part is bounded as OpenLink bounds it: a maximum heart rate in [HEART_RATE_RANGE], at most [MAX_ZONES] strictly
 * rising lower bounds each in the same range, a unit `m` (metric) or `i` (imperial). [of] drops what is out of bound.
 */
data class WearLinkStartProfile(
    val maxHeartRateBpm: Int? = null,
    val zoneBoundsBpm: List<Int> = emptyList(),
    val imperial: Boolean? = null,
) {
    val isEmpty: Boolean get() = maxHeartRateBpm == null && zoneBoundsBpm.isEmpty() && imperial == null

    /** The trailing field of a `start` line. */
    fun format(): String =
        "p${maxHeartRateBpm ?: NONE}:${zoneBoundsBpm.takeIf { it.isNotEmpty() }?.joinToString(",") ?: NONE}:" +
            (imperial?.let { if (it) "i" else "m" } ?: NONE)

    companion object {
        val HEART_RATE_RANGE: IntRange = 30..250
        const val MAX_ZONES: Int = 5
        private const val NONE = "-"
        private val SHAPE = Regex("p([0-9]{2,3}|-):([0-9]{2,3}(?:,[0-9]{2,3}){0,4}|-):([mi]|-)")

        /** A profile of the parts in bound; null when none is. */
        fun of(maxHeartRateBpm: Int?, zoneBoundsBpm: List<Int>, imperial: Boolean?): WearLinkStartProfile? {
            val bounds = zoneBoundsBpm.takeIf { it.size <= MAX_ZONES && it.all { b -> b in HEART_RATE_RANGE } && it.zipWithNext().all { (a, b) -> a < b } }
            return WearLinkStartProfile(maxHeartRateBpm?.takeIf { it in HEART_RATE_RANGE }, bounds.orEmpty(), imperial).takeUnless { it.isEmpty }
        }

        /** Whether [field] has a profile's shape, which no goal has (a goal starts with letters, then a colon or its end). */
        fun looksLike(field: String): Boolean = SHAPE.matches(field)

        /** Null unless [field] is a profile in bound with at least one part, written as [format] writes it. */
        fun parse(field: String): WearLinkStartProfile? {
            val match = SHAPE.matchEntire(field) ?: return null
            val (max, bounds, unit) = match.destructured
            val parsed = of(
                max.takeIf { it != NONE }?.toIntOrNull(),
                if (bounds == NONE) emptyList() else bounds.split(',').map { it.toInt() },
                when (unit) { "i" -> true; "m" -> false; else -> null },
            ) ?: return null
            // A part out of bound makes the whole field malformed, not a shorter profile.
            return parsed.takeIf { it.format() == field }
        }
    }
}
