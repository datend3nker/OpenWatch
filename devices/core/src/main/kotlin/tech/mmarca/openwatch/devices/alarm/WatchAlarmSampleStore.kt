package tech.mmarca.openwatch.devices.alarm

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the watches' own alarm clocks showed when they looked, as the watches sent it (`SINCE al`): the
 * same sample the phone takes of its own clock ([AlarmClockSampler]), so [mergeAlarmSamples] can put the two
 * into one. Bounded: the newest [MAX_SAMPLES] stay. A look at a time already kept is the same look
 * again (a sync that comes twice) and replaces it. [samplesFlow] is the memory a binder thread reads.
 */
@Singleton
class WatchAlarmSampleStore(private val prefs: SharedPreferences) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE))

    private val held = MutableStateFlow(read())

    /** The kept samples, oldest first; empty for a phone with no watch that keeps them. */
    val samplesFlow: StateFlow<List<AlarmClockSample>> get() = held

    /** Keeps [samples]; one without a time is dropped. */
    @Synchronized
    fun add(samples: List<AlarmClockSample>) {
        if (samples.isEmpty()) return
        val all = (held.value.associateBy { it.sampledAtMillis } + samples.filter { it.sampledAtMillis > 0L }.associateBy { it.sampledAtMillis })
            .values.sortedBy { it.sampledAtMillis }.takeLast(MAX_SAMPLES)
        prefs.edit { putString(KEY_SAMPLES, all.joinToString(SEPARATOR) { "${it.sampledAtMillis}:${it.setForMillis ?: 0L}" }) }
        held.value = all
    }

    private fun read(): List<AlarmClockSample> =
        prefs.getString(KEY_SAMPLES, null).orEmpty().split(SEPARATOR).mapNotNull { part ->
            val (at, setFor) = part.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
            AlarmClockSample(at.toLongOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null, setFor.toLongOrNull()?.takeIf { it > 0L })
        }

    companion object {
        const val MAX_SAMPLES: Int = 200
        private const val PREFS_FILE = "watch_alarm_samples"
        private const val KEY_SAMPLES = "samples"
        private const val SEPARATOR = ","
    }
}

/**
 * The phone's samples and the watches' as one list, oldest first, one sample a time, each keeping its own
 * time: an alarm is set at a time when its own source says so, or when the other source's last look before
 * it saw an alarm still to ring after it (an alarm set on the watch the phone never sees, and the reverse).
 * With no watch samples the list is the phone's, unchanged.
 */
fun mergeAlarmSamples(phone: List<AlarmClockSample>, watch: List<AlarmClockSample>): List<AlarmClockSample> {
    if (watch.isEmpty()) return phone
    fun pending(own: AlarmClockSample, other: List<AlarmClockSample>): Long? =
        own.setForMillis ?: other.lastOrNull { it.sampledAtMillis <= own.sampledAtMillis }
            ?.setForMillis?.takeIf { it > own.sampledAtMillis }
    val sortedPhone = phone.sortedBy { it.sampledAtMillis }
    val sortedWatch = watch.sortedBy { it.sampledAtMillis }
    val merged = sortedPhone.map { AlarmClockSample(it.sampledAtMillis, pending(it, sortedWatch)) } +
        sortedWatch.map { AlarmClockSample(it.sampledAtMillis, pending(it, sortedPhone)) }
    // Two looks at one time: an alarm seen by either stands.
    return merged.groupBy { it.sampledAtMillis }
        .map { (at, same) -> AlarmClockSample(at, same.mapNotNull { it.setForMillis }.minOrNull()) }
        .sortedBy { it.sampledAtMillis }
}
