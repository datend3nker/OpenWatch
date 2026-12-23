package tech.mmarca.openwatch.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.devices.core.RecordedWorkoutFix
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPort

/**
 * One workout's phone GPS: the positions the [source] hears go to the watch, no oftener than every [sendEveryMillis], so it can leave
 * its own GPS off. The watch decides which it uses, and takes its own GPS back when none reach it: nothing here has to
 * succeed for the route to be kept. Positions are held in memory until the watch has them, at most [MAX_HELD] and no
 * older than [MAX_AGE_MILLIS], and are never logged.
 */
internal class PhoneGpsFeed(
    private val source: PhoneLocationSource,
    private val clock: () -> Long,
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    private val send: suspend (List<RecordedWorkoutFix>) -> Boolean,
    private val sendEveryMillis: Long = SEND_MILLIS,
) {
    private val held = ArrayDeque<PhoneFix>()
    private val heard = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null
    private var listening = false
    private var retryAfter = 0L

    /** Begins listening and sending; a repeat changes nothing, and a refused start is tried again after a while. */
    @Synchronized
    fun start() {
        if (!enabled()) return stop()
        if (!listening) {
            if (clock() < retryAfter) return
            retryAfter = clock() + RETRY_MILLIS
            listening = source.start(::hear, ::failed) == PhoneLocationSource.Start.STARTED
            if (!listening) return
        }
        if (job == null) job = scope.launch { run() }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
        if (listening) source.stop()
        listening = false
        retryAfter = 0L
        held.clear()
    }

    @Synchronized
    private fun hear(fix: PhoneFix) {
        held.addLast(fix)
        while (held.size > MAX_HELD) held.removeFirst()
        heard.trySend(Unit)
    }

    @Synchronized
    private fun failed() {
        listening = false
        held.clear()
    }

    /**
     * Sends as positions arrive, not on a timer: the location callbacks wake a phone whose screen is off, a delay
     * would not.
     */
    private suspend fun run() {
        var notBefore = clock() + sendEveryMillis
        for (ignored in heard) {
            if (!enabled()) return stop()
            if (clock() < notBefore) continue
            notBefore = clock() + sendEveryMillis
            // Oldest first, until the backlog of a short break in the link is sent.
            while (true) {
                val batch = next()
                if (batch.isEmpty()) break
                if (!send(batch.map(::toSent))) {
                    // A watch out of reach is not dialled every few seconds; it has its own GPS back by then.
                    notBefore = clock() + FAIL_MILLIS
                    break
                }
                sent(batch)
            }
        }
    }

    @Synchronized
    private fun next(): List<PhoneFix> {
        val now = clock()
        while (held.isNotEmpty() && now - held.first().atMillis > MAX_AGE_MILLIS) held.removeFirst()
        return held.take(RecordedWorkoutPort.MAX_PHONE_FIXES)
    }

    @Synchronized
    private fun sent(batch: List<PhoneFix>) {
        while (held.isNotEmpty() && held.first().atMillis <= batch.last().atMillis) held.removeFirst()
    }

    private fun toSent(fix: PhoneFix) = RecordedWorkoutFix(
        ageMillis = (clock() - fix.atMillis).coerceIn(0L, MAX_AGE_MILLIS),
        latitude = fix.latitude,
        longitude = fix.longitude,
        accuracyMeters = fix.accuracyMeters?.toDouble(),
        altitudeMeters = fix.altitudeMeters,
        speedMetersPerSecond = fix.speedMetersPerSecond?.toDouble(),
    )

    companion object {
        const val SEND_MILLIS = 3_000L
        const val FAIL_MILLIS = 10_000L
        const val MAX_AGE_MILLIS = 30_000L
        const val MAX_HELD = 30
        const val RETRY_MILLIS = 30_000L
    }
}
