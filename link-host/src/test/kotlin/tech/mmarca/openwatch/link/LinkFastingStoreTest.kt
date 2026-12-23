package tech.mmarca.openwatch.link

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openlink.OpenLink
import tech.mmarca.openlink.OpenLinkFastingAction
import tech.mmarca.openlink.OpenLinkFastingEvent
import tech.mmarca.openlink.OpenLinkFastingPlan
import tech.mmarca.openlink.OpenLinkFastingWindow
import tech.mmarca.openlink.OpenLinkTrust
import tech.mmarca.openlink.host.OpenLinkClientRecord
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.core.SharedFastingAction
import tech.mmarca.openwatch.devices.core.SharedFastingEvent
import tech.mmarca.openwatch.devices.core.SharedFastingPlan
import tech.mmarca.openwatch.devices.core.SharedFastingWindow

class LinkFastingStoreTest {

    private val prefs = FakeSharedPreferences()
    private val vitals = "tech.mmarca.openvitals"
    private val published = mutableListOf<OpenLinkFastingEvent>()
    private val restored = mutableListOf<OpenLinkFastingEvent>()
    private var now = 500L

    private fun record(capabilities: Set<String> = setOf(OpenLink.CAPABILITY_FASTING)) =
        OpenLinkClientRecord(vitals, "sig", OpenLinkTrust.TRUSTED, capabilities)

    private fun store(vararg records: OpenLinkClientRecord = arrayOf(record())) =
        LinkFastingStore(prefs, MutableStateFlow(records.toList()), { published += it }, { restored += it }, { now })

    private val plan = OpenLinkFastingPlan(listOf(OpenLinkFastingWindow(1_000, 5_000)), "16:8", listOf(6_000), listOf(2_000))
    private val shared = SharedFastingPlan(listOf(SharedFastingWindow(1_000, 5_000)), "16:8", listOf(6_000), listOf(2_000))

    private fun event(id: String, action: SharedFastingAction, at: Long) = SharedFastingEvent(id, action, at)

    @Test
    fun `there is nothing to tell a watch before a plan, and a plan survives a restart`() {
        assertNull(store().plan())
        store().accept(vitals, plan)
        assertEquals(shared, store().plan())
    }

    @Test
    fun `an event is stored, published once, and kept until it is acknowledged`() {
        val store = store()
        val tap = event("a", SharedFastingAction.BREAK, 3_000)

        assertEquals(listOf("a"), store.take(listOf(tap)))
        assertEquals(listOf("a"), store.take(listOf(tap)))
        assertEquals(listOf(OpenLinkFastingEvent("a", OpenLinkFastingAction.BREAK, 3_000)), published)

        store().restore()
        assertEquals(published, restored)

        store.acknowledged(vitals, listOf("a"))
        restored.clear()
        store().restore()
        assertTrue(restored.isEmpty())
        // Sent again by a watch that missed the answer: known, not published.
        assertEquals(listOf("a"), store().take(listOf(tap)))
        assertEquals(1, published.size)
    }

    @Test
    fun `a plan says which actions its author knew of`() {
        val store = store()
        store.take(listOf(event("a", SharedFastingAction.START, 3_000)))
        store.accept(vitals, plan)
        assertEquals(0L, store.plan()?.absorbedThroughMillis)

        store.acknowledged(vitals, listOf("a"))
        store.accept(vitals, plan)
        assertEquals(3_000L, store().plan()?.absorbedThroughMillis)
    }

    @Test
    fun `what one app acknowledged, another's plan did not know`() {
        val store = store()
        store.take(listOf(event("a", SharedFastingAction.BREAK, 3_000)))
        store.acknowledged("another.app", listOf("a"))
        store.accept(vitals, plan)
        assertEquals(0L, store.plan()?.absorbedThroughMillis)
    }

    @Test
    fun `a stop empties the plan until the app sends another`() {
        val store = store()
        store.accept(vitals, plan)
        store.take(listOf(event("x", SharedFastingAction.STOP, 3_000)))
        assertEquals(SharedFastingPlan(), store().plan())
    }

    @Test
    fun `a stop from before the plan leaves the plan`() {
        val store = store()
        now = 4_000
        store.accept(vitals, plan)
        store.take(listOf(event("x", SharedFastingAction.STOP, 3_000)))
        // The plan stays, and says its author did not know of the stop.
        assertEquals(shared, store().plan())
        assertEquals(0L, store().plan()?.absorbedThroughMillis)
    }

    @Test
    fun `an action not yet acknowledged, from this watch or another, is never counted as known`() {
        val store = store()
        store.take(listOf(event("a", SharedFastingAction.START, 1_000), event("b", SharedFastingAction.BREAK, 2_000)))
        store.acknowledged(vitals, listOf("b"))
        store.accept(vitals, plan)
        assertEquals(999L, store.plan()?.absorbedThroughMillis)

        store.acknowledged(vitals, listOf("a"))
        store.accept(vitals, plan)
        assertEquals(2_000L, store.plan()?.absorbedThroughMillis)
        store.take(listOf(event("late", SharedFastingAction.BREAK, 1_500)))
        assertEquals(1_499L, store().plan()?.absorbedThroughMillis)
    }

    @Test
    fun `a revoked app's plan is gone for good`() {
        store().accept(vitals, plan)
        assertEquals(SharedFastingPlan(), store(record(emptySet())).plan())
        assertEquals(SharedFastingPlan(), store().plan())
    }

    @Test
    fun `an impossible event is not published but the watch may forget it`() {
        assertEquals(listOf("no id"), store().take(listOf(event("no id", SharedFastingAction.START, 3_000))))
        assertTrue(published.isEmpty())
    }
}
