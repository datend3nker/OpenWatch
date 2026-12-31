package tech.mmarca.openwatch.wear

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import tech.mmarca.openwatch.wearlink.DaySummary

/**
 * Active energy the watch worked out itself for a span: a saved workout (`WorkoutMetrics.energy`),
 * or a step minute outside every workout (`WalkingEnergy`).
 */
data class EnergySpan(val startMillis: Long, val endMillis: Long, val activeKcal: Double)

/**
 * A day's active energy on the watch: the phone's total, plus what the watch recorded and the total
 * does not hold yet. The phone names what its total includes ([DaySummary.includedWorkouts],
 * [DaySummary.walkedUntil]), so once it has it, its figure replaces the watch's estimate and nothing
 * counts twice. A total from a phone that names nothing stands alone, and one without any walking
 * energy of this app gets none from the watch: what it holds may be another app's walking. A workout
 * across midnight is shared out by its time on each day, as Health Connect's daily totals share a record.
 */
object DayActiveEnergy {

    /** Null when neither the phone nor the watch has anything for [date]. */
    fun of(date: LocalDate, zone: ZoneId, phone: DaySummary?, workouts: List<EnergySpan>, walking: List<EnergySpan> = emptyList()): Int? {
        val total = phone?.activeKcal
        val included = phone?.includedWorkouts
        if (total != null && included == null) return total
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val missingWorkouts = workouts.filterNot { total != null && included.orEmpty().contains(Math.floorDiv(it.startMillis, MILLIS_PER_SECOND)) }
        val walkedUntil = if (total == null) 0L else phone.walkedUntil?.takeIf { it > 0 }
        val missingWalking = if (walkedUntil == null) emptyList() else walking.filter { it.startMillis / MILLIS_PER_SECOND > walkedUntil }
        val missing = (missingWorkouts + missingWalking).filter { it.startMillis < until && it.endMillis > from && it.endMillis > it.startMillis }
        if (missing.isEmpty()) return total
        val own = missing.sumOf { it.activeKcal * (minOf(it.endMillis, until) - maxOf(it.startMillis, from)) / (it.endMillis - it.startMillis) }
        return (total ?: 0) + own.roundToInt()
    }

    private const val MILLIS_PER_SECOND = 1000L
}
