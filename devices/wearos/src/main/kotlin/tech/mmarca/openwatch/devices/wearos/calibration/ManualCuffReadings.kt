package tech.mmarca.openwatch.devices.wearos.calibration

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.healthcalculations.signal.CuffReading
import tech.mmarca.openwatch.data.repository.contract.CuffReadingSource

/** Why a hand-entered cuff reading is refused; the value was never kept. */
enum class ManualCuffProblem { SYSTOLIC_RANGE, DIASTOLIC_RANGE, ORDER, PULSE_RANGE, FUTURE }

/** What [ManualCuffReadings.add] did. */
sealed interface ManualCuffAdd {
    /** Kept; [dropped] are the times of the readings less than a minute from it that it replaced (their pairs are stale). */
    data class Kept(val dropped: List<Long> = emptyList()) : ManualCuffAdd {
        val replaced: Boolean get() = dropped.isNotEmpty()
    }

    data class Refused(val problem: ManualCuffProblem) : ManualCuffAdd
}

/**
 * The cuff readings the wearer measured by hand and typed in, for the pairing with the watch's pulse-wave windows
 * ([BpCalibrationPairs]) when no monitor sends them. They are health data and stay on the phone: kept in a private
 * preferences file of their own, never written to Health Connect, never handed over OpenLink, never logged and never
 * in a debug CSV beyond the hour the pairs' CSV keeps ([BpPairsCsv]). The pairing reads them through
 * [CuffReadingSource] beside any monitor's readings.
 */
@Singleton
class ManualCuffReadings(
    private val prefs: SharedPreferences,
    private val clock: () -> Long,
) : CuffReadingSource {

    @Inject
    constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), System::currentTimeMillis)

    /** Whether [reading] is one a cuff could give and was not taken in the future; null when it is. */
    fun check(reading: CuffReading): ManualCuffProblem? = check(reading, clock())

    /** Keeps [reading] unless [check] refuses it; one less than a minute from another replaces that one. */
    @Synchronized
    fun add(reading: CuffReading): ManualCuffAdd {
        check(reading)?.let { return ManualCuffAdd.Refused(it) }
        val (near, others) = all().partition { near(it.atMillis, reading.atMillis) }
        write(others + reading)
        return ManualCuffAdd.Kept(near.map { it.atMillis })
    }

    /** Whether a kept reading is less than a minute from [atMillis], so entering one there would replace it. */
    @Synchronized
    fun hasNear(atMillis: Long): Boolean = all().any { near(it.atMillis, atMillis) }

    /** Drops the reading taken at [atMillis]. */
    @Synchronized
    fun remove(atMillis: Long) = write(all().filterNot { it.atMillis == atMillis })

    /** Every reading kept, oldest first. */
    @Synchronized
    fun all(): List<CuffReading> =
        (prefs.getString(KEY, null) ?: "").lineSequence().mapNotNull(::decode).sortedBy { it.atMillis }.toList()

    override suspend fun readings(): List<CuffReading> = all()

    private fun write(readings: List<CuffReading>) {
        prefs.edit { putString(KEY, readings.sortedBy { it.atMillis }.joinToString("\n", transform = ::encode)) }
    }

    internal companion object {
        const val PREFS = "manual_cuff_readings"
        private const val KEY = "readings"
        private const val FIELDS = 4
        const val MIN_SYSTOLIC = 70
        const val MAX_SYSTOLIC = 260
        const val MIN_DIASTOLIC = 40
        const val MAX_DIASTOLIC = 150
        const val MIN_PULSE = 30
        const val MAX_PULSE = 220
        private const val SAME_READING_MILLIS = 60_000L

        fun check(reading: CuffReading, now: Long): ManualCuffProblem? = when {
            reading.systolicMmHg !in MIN_SYSTOLIC..MAX_SYSTOLIC -> ManualCuffProblem.SYSTOLIC_RANGE
            reading.diastolicMmHg !in MIN_DIASTOLIC..MAX_DIASTOLIC -> ManualCuffProblem.DIASTOLIC_RANGE
            reading.systolicMmHg <= reading.diastolicMmHg -> ManualCuffProblem.ORDER
            reading.pulseBpm != CuffReadingSource.NO_PULSE && reading.pulseBpm !in MIN_PULSE..MAX_PULSE -> ManualCuffProblem.PULSE_RANGE
            reading.atMillis > now -> ManualCuffProblem.FUTURE
            else -> null
        }

        private fun near(a: Long, b: Long): Boolean = kotlin.math.abs(a - b) < SAME_READING_MILLIS

        fun encode(r: CuffReading): String = "${r.atMillis},${r.systolicMmHg},${r.diastolicMmHg},${r.pulseBpm}"

        fun decode(line: String): CuffReading? {
            val f = line.split(',')
            if (f.size != FIELDS) return null
            return CuffReading(
                f[0].toLongOrNull() ?: return null,
                f[1].toIntOrNull() ?: return null,
                f[2].toIntOrNull() ?: return null,
                f[3].toIntOrNull() ?: return null,
            )
        }
    }
}
