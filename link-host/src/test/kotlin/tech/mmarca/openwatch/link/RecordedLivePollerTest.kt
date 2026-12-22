package tech.mmarca.openwatch.link

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openwatch.devices.core.RecordedWorkoutLive
import tech.mmarca.openwatch.devices.core.RecordedWorkoutLiveAnswer
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase

/** Synthetic figures only. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecordedLivePollerTest {

    @Test
    fun `an answer begun before a control command was answered is not published`() = runTest {
        val published = mutableListOf<OpenLinkLiveMetrics>()
        var generation = 0
        val gate = CompletableDeferred<Unit>()
        var asks = 0
        val poller = RecordedLivePoller(
            scope = this,
            clock = { 1L },
            hasListener = { true },
            phase = { RecordedWorkoutPhase.RECORDING },
            controlPending = { false },
            generation = { generation },
            isCurrent = { true },
            ask = {
                asks++
                if (asks == 1) gate.await()
                RecordedWorkoutLiveAnswer.Figures(RecordedWorkoutLive(elapsedSeconds = 10, heartRateBpm = 100))
            },
            publish = { published += it },
            over = {},
        )
        poller.start()
        advanceTimeBy(5_000); runCurrent()
        // A lap was answered while the first ask was on the link.
        generation++
        gate.complete(Unit)
        runCurrent()
        assertTrue("the older answer is dropped", published.isEmpty())
        advanceTimeBy(2_000); runCurrent()
        assertEquals("the next ask is published", 1, published.size)
        poller.stop()
    }
}
