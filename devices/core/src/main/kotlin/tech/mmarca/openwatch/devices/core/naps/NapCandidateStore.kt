package tech.mmarca.openwatch.devices.core.naps

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tech.mmarca.healthcalculations.insights.WearNaps
import tech.mmarca.healthcalculations.insights.WearNaps.NapAnswer
import tech.mmarca.healthcalculations.insights.WearNaps.NapReason

/** A candidate a re-estimate just found, with the zone offset its onset had. */
data class FreshNap(val reason: NapReason, val offsetSeconds: Int)

/**
 * The naps the estimate found and the wearer has not answered, with the answers. The one place a nap's
 * fate is decided, whoever answers: the watch, the phone's notification or the card in the app all end in
 * [answer], so a nap answered anywhere is gone everywhere.
 *
 * Rules (the wearer's): a candidate is never written as sleep before a yes; a candidate nobody answered
 * expires [EXPIRY] after its end and is never written; a no always wins ([WearNaps.resolve]); each
 * candidate is answered on its own, by its own interval. [update] is the library's [WearNaps.update]
 * over the stored candidates and answers. Candidates, answers and written sessions belong to the watch
 * ([NapCandidate.deviceId]): one watch's sync never writes, removes or answers another's. A confirmed
 * candidate stays [CONFIRMED_KEEP] after its end (its session stays in Health Connect when it goes; only a no
 * removes the session). Bounded: [MAX_CANDIDATES] candidates, [MAX_ANSWERS] answers. Kept in
 * SharedPreferences; without them (a test) in memory only.
 */
@Singleton
class NapCandidateStore(
    private val prefs: SharedPreferences?,
    private val observers: Set<NapCandidateObserver> = emptySet(),
) {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        observers: @JvmSuppressWildcards Set<NapCandidateObserver>,
    ) : this(context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE), observers)

    private val held = MutableStateFlow(readCandidates())
    private var answers: List<DeviceAnswer> = readAnswers()
    private var written: Set<String> = readWritten()
    private var counter: Int = prefs?.getInt(KEY_COUNTER, 0) ?: 0

    /** Every candidate kept, by onset: the unconfirmed ones and those a yes (or the skip) confirmed. */
    val candidates: StateFlow<List<NapCandidate>> get() = held

    /** The candidates still to ask at [now], oldest first: unconfirmed and not expired; of one watch, or of all for null. */
    fun open(now: Instant, deviceId: String? = null): List<NapCandidate> =
        held.value.filter { !it.confirmed && !expired(it.reason, now) && (deviceId == null || it.deviceId == deviceId) }.sortedBy { it.from }

    /** The candidates the wearer confirmed, or the skip did, of one watch or of all for null. */
    fun confirmed(deviceId: String? = null): List<NapCandidate> = held.value.filter { it.confirmed && (deviceId == null || it.deviceId == deviceId) }

    /** The nap sessions of [deviceId] the sync wrote (by onset, epoch milliseconds), so a later no or a changed span can remove them. */
    @Synchronized
    fun writtenOnsets(deviceId: String): Set<Long> = written.mapNotNull { entry -> entry.split(SEP, limit = 2).takeIf { it.size == 2 && it[0] == deviceId }?.get(1)?.toLongOrNull() }.toSet()

    /** Replaces what is recorded as written for [deviceId] with [onsets]; those older than [WRITTEN_KEEP] are forgotten. */
    @Synchronized
    fun setWritten(deviceId: String, onsets: Set<Long>, now: Instant) {
        val keep = now.minus(WRITTEN_KEEP).toEpochMilli()
        val others = written.filterNot { it.startsWith(deviceId + SEP) }
        written = (others + onsets.filter { it >= keep }.map { deviceId + SEP + it }).toSet()
        prefs?.edit { putString(KEY_WRITTEN, written.joinToString("\n")) }
    }

    /**
     * After an estimate of [deviceId]: [fresh] candidates merged into that watch's kept ones, its answers applied, the
     * expired dropped. [autoConfirm] says which unconfirmed ones need no question; each of those is answered yes and
     * marked [NapCandidate.auto].
     */
    fun update(deviceId: String, fresh: List<FreshNap>, now: Instant, autoConfirm: (NapReason) -> Boolean = { false }) {
        val events = ArrayList<Pair<NapCandidate, NapState>>()
        synchronized(this) {
            val all = held.value
            val others = all.filter { it.deviceId != deviceId }
            val known = all.filter { it.deviceId == deviceId }
            val mine = answers.filter { it.deviceId == deviceId }.map { it.answer }
            val live = fresh.filter { !expired(it.reason, now) || known.any { k -> k.confirmed && overlaps(k.reason, it.reason) } }
            var merged = WearNaps.merge(known.map { it.reason }, live.map { it.reason })
            val auto = merged.filter { !it.confirmed && mine.none { a -> overlaps(a, it) } && autoConfirm(it) }
            var answered = mine
            if (auto.isNotEmpty()) {
                answered = answered + auto.map { NapAnswer(it.nap.onset, it.nap.end, true) }
                answers = pruned(answers + auto.map { DeviceAnswer(deviceId, NapAnswer(it.nap.onset, it.nap.end, true)) }, now)
            }
            merged = WearNaps.resolve(merged, answered)
            val next = ArrayList<NapCandidate>()
            for (reason in merged) {
                val before = known.filter { overlaps(it.reason, reason) }
                if (reason.confirmed && aged(reason, now)) {
                    // Past its keep: forgotten, its session stays where it is.
                    before.forEach { forget(deviceId, it) }
                    continue
                }
                if (!reason.confirmed && expired(reason, now)) {
                    before.firstOrNull()?.let { events += it to NapState.EXPIRED }
                    continue
                }
                val isAuto = auto.any { overlaps(it, reason) } || (reason.confirmed && before.any { it.auto })
                val candidate = NapCandidate(
                    id = before.firstOrNull()?.id ?: nextId(),
                    deviceId = deviceId,
                    reason = reason,
                    offsetSeconds = live.firstOrNull { overlaps(reason, it.reason) }?.offsetSeconds ?: before.firstOrNull()?.offsetSeconds ?: 0,
                    auto = isAuto,
                )
                next += candidate
                when {
                    before.isEmpty() && isAuto -> events += candidate to NapState.AUTO
                    before.isEmpty() -> events += candidate to NapState.UNANSWERED
                    !before.any { it.confirmed } && candidate.confirmed -> events += candidate to if (isAuto) NapState.AUTO else NapState.YES
                }
            }
            known.filter { old ->
                next.none { overlaps(old.reason, it.reason) } && events.none { it.first.id == old.id } &&
                    (!old.confirmed || answered.any { a -> !a.slept && overlaps(a, old.reason) })
            }.forEach { events += it to if (answered.any { a -> !a.slept && overlaps(a, it.reason) }) NapState.NO else NapState.EXPIRED }
            commit((others + next).take(MAX_CANDIDATES), now)
        }
        notify(events)
        observers.forEach { runCatching { it.onRefresh(now) } }
    }

    /** The wearer's answer of [deviceId] for the span [from] to [to]. Returns the candidates it settled. */
    fun answer(deviceId: String, from: Instant, to: Instant, slept: Boolean, now: Instant): List<NapCandidate> {
        val events = ArrayList<Pair<NapCandidate, NapState>>()
        synchronized(this) {
            if (!to.isAfter(from)) return emptyList()
            val given = DeviceAnswer(deviceId, NapAnswer(from, to, slept))
            answers = pruned(answers.filterNot { it.deviceId == deviceId && it.answer.from == from && it.answer.to == to } + given, now)
            val mine = answers.filter { it.deviceId == deviceId }.map { it.answer }
            val before = held.value
            val next = ArrayList<NapCandidate>()
            for (old in before) {
                if (old.deviceId != deviceId) {
                    next += old
                    continue
                }
                val reason = WearNaps.resolve(listOf(old.reason), mine).firstOrNull()
                if (reason == null) {
                    events += old to NapState.NO
                } else {
                    val candidate = old.copy(reason = reason, auto = old.auto && reason.confirmed)
                    next += candidate
                    if (candidate.confirmed && !old.confirmed) events += candidate to NapState.YES
                }
            }
            commit(next, now)
        }
        notify(events)
        return events.map { it.first }
    }

    /** Answers the candidate [id] over its own span; false when it is gone (answered or expired elsewhere). */
    fun answerCandidate(id: Int, slept: Boolean, now: Instant): Boolean {
        val candidate = held.value.firstOrNull { it.id == id } ?: return false
        answer(candidate.deviceId, candidate.from, candidate.to, slept, now)
        return true
    }

    private fun forget(deviceId: String, candidate: NapCandidate) {
        written = written - (deviceId + SEP + candidate.from.toEpochMilli())
    }

    private fun commit(next: List<NapCandidate>, now: Instant) {
        held.value = next.sortedBy { it.from }
        prefs?.edit {
            putString(KEY_CANDIDATES, held.value.joinToString("\n") { NapCandidateCodec.format(it) })
            putString(KEY_ANSWERS, answers.joinToString("\n") { NapCandidateCodec.formatAnswer(it) })
            putString(KEY_WRITTEN, written.joinToString("\n"))
            putInt(KEY_COUNTER, counter)
        }
    }

    private fun notify(events: List<Pair<NapCandidate, NapState>>) {
        for ((candidate, state) in events) observers.forEach { runCatching { it.onState(candidate, state) } }
    }

    private fun nextId(): Int {
        counter = if (counter == Int.MAX_VALUE) 1 else counter + 1
        return counter
    }

    private fun pruned(all: List<DeviceAnswer>, now: Instant): List<DeviceAnswer> =
        all.filter { it.answer.to.isAfter(now.minus(ANSWER_KEEP)) }.distinct().takeLast(MAX_ANSWERS)

    private fun readCandidates(): List<NapCandidate> =
        prefs?.getString(KEY_CANDIDATES, null).orEmpty().lines().mapNotNull { if (it.isBlank()) null else NapCandidateCodec.parse(it) }
            .sortedBy { it.from }.take(MAX_CANDIDATES)

    private fun readAnswers(): List<DeviceAnswer> =
        prefs?.getString(KEY_ANSWERS, null).orEmpty().lines().mapNotNull { if (it.isBlank()) null else NapCandidateCodec.parseAnswer(it) }.takeLast(MAX_ANSWERS)

    private fun readWritten(): Set<String> = prefs?.getString(KEY_WRITTEN, null).orEmpty().lines().filter { it.contains(SEP) }.toSet()

    companion object {
        /** An unanswered candidate is dropped this long after its end, and never written. */
        val EXPIRY: Duration = Duration.ofDays(3)

        /** A confirmed candidate is kept (so a later no can still remove its session) this long after its end. */
        val CONFIRMED_KEEP: Duration = Duration.ofDays(14)
        val ANSWER_KEEP: Duration = Duration.ofDays(14)
        private val WRITTEN_KEEP: Duration = Duration.ofDays(14)
        const val MAX_CANDIDATES: Int = 60
        const val MAX_ANSWERS: Int = 200
        private const val SEP = "|"
        private const val PREFS_FILE = "nap_candidates"
        private const val KEY_CANDIDATES = "candidates"
        private const val KEY_ANSWERS = "answers"
        private const val KEY_WRITTEN = "written"
        private const val KEY_COUNTER = "counter"

        fun expired(reason: NapReason, now: Instant): Boolean = reason.nap.end.isBefore(now.minus(EXPIRY))

        private fun aged(reason: NapReason, now: Instant): Boolean = reason.nap.end.isBefore(now.minus(CONFIRMED_KEEP))

        private fun overlaps(a: NapReason, b: NapReason) = a.nap.onset.isBefore(b.nap.end) && b.nap.onset.isBefore(a.nap.end)

        private fun overlaps(a: NapAnswer, b: NapReason) = a.from.isBefore(b.nap.end) && b.nap.onset.isBefore(a.to)
    }
}
