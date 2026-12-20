package tech.mmarca.openwatch.features.naps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import tech.mmarca.openwatch.devices.core.naps.NapCandidate
import tech.mmarca.openwatch.devices.core.naps.NapCandidateStore

/** What the card shows: the question at the head of the queue (null when none is open), and the clear naps taken without asking. */
data class NapQuestionState(val question: NapCandidate? = null, val taken: List<NapCandidate> = emptyList())

/**
 * The queue of nap questions as the store holds it: the oldest open candidate, one after another until each is answered
 * or has expired. A clear nap taken without the question is shown for [UNDO_WINDOW] after it ended, with Undo (a No,
 * which removes the session and counts as a negative label).
 */
@HiltViewModel
class NapQuestionViewModel @Inject constructor(
    private val store: NapCandidateStore,
) : ViewModel() {

    private val clock: () -> Instant = Instant::now

    val state: StateFlow<NapQuestionState> = store.candidates
        .map { stateOf(it, clock()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), stateOf(store.candidates.value, clock()))

    fun answer(id: Int, slept: Boolean) {
        store.answerCandidate(id, slept, clock())
    }

    fun undo(id: Int) {
        store.answerCandidate(id, slept = false, now = clock())
    }

    companion object {
        val UNDO_WINDOW: Duration = Duration.ofDays(1)
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        internal fun stateOf(candidates: List<NapCandidate>, now: Instant): NapQuestionState = NapQuestionState(
            question = candidates.filter { !it.confirmed && !NapCandidateStore.expired(it.reason, now) }.minByOrNull { it.from },
            taken = candidates.filter { it.confirmed && it.auto && it.to.isAfter(now.minus(UNDO_WINDOW)) }.sortedBy { it.from },
        )
    }
}
