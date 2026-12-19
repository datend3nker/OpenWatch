package tech.mmarca.openwatch.devices.alarm

import android.app.AlarmManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the phone had an alarm clock set when it was looked at: [setForMillis] is when the
 * next one rings, or null when none is set. [sampledAtMillis] is when the phone looked.
 */
data class AlarmClockSample(val sampledAtMillis: Long, val setForMillis: Long?) {
    val alarmSet: Boolean get() = setForMillis != null
}

/**
 * Samples `AlarmManager.getNextAlarmClock()` (no permission) and keeps the last [MAX_SAMPLES]
 * with their times. A morning check-in reads the sample from before the night, so a later
 * sample does not replace it. Nothing leaves the phone from here: no OpenLink capability or
 * Health Connect record carries it yet.
 */
@Singleton
class AlarmClockSampler(
    private val prefs: SharedPreferences,
    private val nextAlarmMillis: () -> Long?,
    private val now: () -> Long = System::currentTimeMillis,
) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE),
        { (context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.nextAlarmClock?.triggerTime },
    )

    private val kept = MutableStateFlow(samples())

    /** The kept samples as they change, for a reader that answers from memory (OpenLink's observations). */
    val samplesFlow: StateFlow<List<AlarmClockSample>> get() = kept

    /** Looks now and keeps what it saw. A failing lookup counts as no alarm. Two syncs ending together keep both samples. */
    @Synchronized
    fun sample(): AlarmClockSample {
        val sample = AlarmClockSample(now(), runCatching(nextAlarmMillis).getOrNull())
        val all = (samples() + sample).takeLast(MAX_SAMPLES)
        prefs.edit { putString(KEY_SAMPLES, all.joinToString(SEPARATOR) { "${it.sampledAtMillis}:${it.setForMillis ?: 0L}" }) }
        kept.value = all
        return sample
    }

    /** The kept samples, oldest first. */
    fun samples(): List<AlarmClockSample> =
        prefs.getString(KEY_SAMPLES, null).orEmpty().split(SEPARATOR).mapNotNull { part ->
            val (at, setFor) = part.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            AlarmClockSample(at.toLongOrNull() ?: return@mapNotNull null, setFor.toLongOrNull()?.takeIf { it > 0L })
        }

    /** The last sample taken at or before [atMillis], or null when there is none. */
    fun lastBefore(atMillis: Long): AlarmClockSample? = samples().lastOrNull { it.sampledAtMillis <= atMillis }

    companion object {
        const val MAX_SAMPLES: Int = 30
        private const val PREFS_FILE = "alarm_clock_samples"
        private const val KEY_SAMPLES = "samples"
        private const val SEPARATOR = ","
    }
}
