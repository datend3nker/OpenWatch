package tech.mmarca.openwatch.devices.wearos

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import tech.mmarca.openwatch.core.performance.DefaultDispatcherProvider
import tech.mmarca.openwatch.data.repository.contract.DeviceRegistry
import tech.mmarca.openwatch.devices.core.SharedFasting
import tech.mmarca.openwatch.devices.core.SharedFastingAction
import tech.mmarca.openwatch.devices.core.SharedFastingEvent
import tech.mmarca.openwatch.devices.core.SharedFastingPlan
import tech.mmarca.openwatch.domain.model.BleSensorDevice
import tech.mmarca.openwatch.wearlink.WearLinkFasting

class WearOsFastingSyncTest {
    private val device = mockk<BleSensorDevice>(relaxed = true)
    private val event = WearLinkFasting.Event("a", WearLinkFasting.Action.BREAK, 3_000)
    private val port = mockk<WearOsNodePort>(relaxed = true) {
        coEvery { pullFastingEvents(any(), any()) } returns listOf(event)
    }
    private val fasting = object : SharedFasting {
        var plan: SharedFastingPlan? = SharedFastingPlan(label = "16:8")
        var stores = true
        val taken = mutableListOf<SharedFastingEvent>()
        override fun plan() = plan
        override val changes = emptyFlow<SharedFastingPlan?>()
        override fun take(events: List<SharedFastingEvent>): List<String> {
            if (!stores) return emptyList()
            taken += events
            return events.map { it.id }
        }
    }
    private val sync = WearOsFastingSync(port, fasting, mockk<DeviceRegistry>(), TestScope(), DefaultDispatcherProvider)
    private val once = object : WearOsLinkRetry {
        override suspend fun <T> run(pull: suspend () -> T): T = pull()
    }

    @Test
    fun `the watch's actions are taken and acknowledged before the plan goes over`() = runTest {
        sync.sync(device, once)

        assert(fasting.taken.single() == SharedFastingEvent("a", SharedFastingAction.BREAK, 3_000))
        coVerifyOrder {
            port.ackFastingEvents(any(), any(), listOf("a"))
            port.pushFasting(any(), any(), WearLinkFasting.Plan(label = "16:8"))
        }
    }

    @Test
    fun `what cannot be stored stays on the watch, which gets no plan then`() = runTest {
        fasting.stores = false
        sync.sync(device, once)

        coVerify(exactly = 0) { port.ackFastingEvents(any(), any(), any()) }
        coVerify(exactly = 0) { port.pushFasting(any(), any(), any()) }
    }

    @Test
    fun `no plan shared, nothing pushed, and a link failure fails nothing`() = runTest {
        fasting.plan = null
        sync.sync(device, once)
        coVerify(exactly = 0) { port.pushFasting(any(), any(), any()) }

        coEvery { port.pullFastingEvents(any(), any()) } throws IllegalStateException("link down")
        sync.sync(device, once)
    }
}
