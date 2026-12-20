package tech.mmarca.openwatch.features.naps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import tech.mmarca.openwatch.devices.core.woke.WokeEntry
import tech.mmarca.openwatch.devices.core.woke.WokeQuestionStore

/** The night "Did you wake up by yourself?" is open for, or null: the store's own rule ([WokeQuestionStore.open]). */
@HiltViewModel
class WokeQuestionViewModel @Inject constructor(private val store: WokeQuestionStore) : ViewModel() {

    private val clock: () -> Long = System::currentTimeMillis

    // The question opens a while after the wake-up with no change of the store, so a tick looks again.
    val open: StateFlow<WokeEntry?> = combine(store.entries, ticks()) { _, _ -> store.open(clock()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), store.open(clock()))

    fun answer(day: Long, natural: Boolean) {
        store.answerDay(day, natural, clock(), ZoneId.systemDefault())
    }

    private fun ticks(): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(TICK_MILLIS)
        }
    }

    private companion object {
        const val TICK_MILLIS = 60_000L
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
