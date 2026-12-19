package tech.mmarca.openwatch.wear

import android.app.AlarmManager
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.wearlink.WearLinkAlarmSample

/**
 * Looks at the watch's own alarm clock ([AlarmManager.getNextAlarmClock], no permission) and keeps what it
 * saw ([WearMetrics.ALARM_SAMPLES]) for the phone, which merges it with its own samples: a night the
 * wearer was woken by an alarm set only on the watch is not a night that woke on its own.
 *
 * It adds no wakeup of its own: it rides on the writes of the sleep minutes the recorder already makes,
 * looks at most every [LOOK_MILLIS] and writes a row only when the alarm differs from the last row or
 * [KEEP_MILLIS] have passed since it, so a quiet day costs a few dozen rows and the phone always has a look
 * from shortly before a wake-up. Which clock app set the alarm is not known to the platform: the call
 * answers for the system's alarm clock, the one a clock app registers with `setAlarmClock`; an app that does
 * not register there is not seen.
 */
internal class WatchAlarmSampler(
    private val store: MetricStore,
    private val nextAlarmMillis: () -> Long?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    constructor(context: Context, store: MetricStore) : this(
        store,
        { (context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.nextAlarmClock?.triggerTime },
    )

    private var scope: CoroutineScope? = null

    @Volatile
    private var lastLook = 0L

    /** Looks at each write of the minutes. Main thread. */
    fun start() {
        if (scope != null) return
        val looking = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = looking
        looking.launch {
            store.updates(WearMetrics.SLEEP_MINUTES).drop(1).conflate().collect {
                val now = clock()
                if (now - lastLook < LOOK_MILLIS) return@collect
                lastLook = now
                sample()
            }
        }
    }

    fun stop() {
        scope?.cancel()
        scope = null
    }

    /** One look; true when it wrote a row. A clock that cannot be asked is no look. */
    internal fun sample(): Boolean {
        val now = clock()
        val setFor = runCatching(nextAlarmMillis).getOrElse { return false }?.takeIf { it > 0L }
        val last = store.latest(WearMetrics.ALARM_SAMPLES)
        if (last != null && last.sampledAtMillis <= now && last.setForMillis == setFor && now - last.sampledAtMillis < KEEP_MILLIS) return false
        val written = store.put(WearMetrics.ALARM_SAMPLES, WearLinkAlarmSample(now, setFor))
        if (written) store.prune(WearMetrics.ALARM_SAMPLES, now)
        return written
    }

    companion object {
        /** At most one look this often, whatever the minutes' writes. */
        const val LOOK_MILLIS: Long = 10 * 60_000L

        /** An unchanged alarm is written again after this long, so the phone has a look from before a wake-up. */
        const val KEEP_MILLIS: Long = 30 * 60_000L
    }
}
