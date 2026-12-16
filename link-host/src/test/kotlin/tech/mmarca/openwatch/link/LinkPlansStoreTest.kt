package tech.mmarca.openwatch.link

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openlink.OpenLink
import tech.mmarca.openlink.OpenLinkPlan
import tech.mmarca.openlink.OpenLinkPlans
import tech.mmarca.openlink.OpenLinkTrust
import tech.mmarca.openlink.host.OpenLinkClientRecord
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.core.SharedPlan

class LinkPlansStoreTest {

    private val prefs = FakeSharedPreferences()
    private val goal = "steps:d2000:d3000p240-299"
    private val vitals = "tech.mmarca.openvitals"

    private fun record(pkg: String, trust: OpenLinkTrust = OpenLinkTrust.TRUSTED, capabilities: Set<String> = setOf(OpenLink.CAPABILITY_PLANS)) =
        OpenLinkClientRecord(pkg, "sig", trust, capabilities)

    private fun store(vararg records: OpenLinkClientRecord) = LinkPlansStore(prefs, MutableStateFlow(records.toList()))
    private fun plans(vararg names: String) = OpenLinkPlans(names.map { OpenLinkPlan(it, goal) })

    @Test
    fun `an app's list replaces its last one and survives a restart`() {
        val first = store(record(vitals))
        first.accept(vitals, plans("A", "B"))
        first.accept(vitals, plans("C"))

        assertEquals(listOf(SharedPlan("C", goal)), store(record(vitals)).current())
    }

    @Test
    fun `an empty list removes the app's plans`() {
        val store = store(record(vitals))
        store.accept(vitals, plans("A"))
        store.accept(vitals, OpenLinkPlans.EMPTY)

        assertEquals(emptyList<SharedPlan>(), store.current())
    }

    @Test
    fun `plans go with the permission`() {
        val store = LinkPlansStore(prefs, MutableStateFlow(listOf(record(vitals))))
        store.accept(vitals, plans("A"))

        assertEquals(emptyList<SharedPlan>(), LinkPlansStore(prefs, MutableStateFlow(listOf(record(vitals, capabilities = emptySet())))).current())
        assertEquals(emptyList<SharedPlan>(), LinkPlansStore(prefs, MutableStateFlow(listOf(record(vitals, OpenLinkTrust.BLOCKED)))).current())
        assertEquals(emptyList<SharedPlan>(), LinkPlansStore(prefs, MutableStateFlow(emptyList())).current())
    }

    @Test
    fun `a name is taken once and the watch gets at most eight`() {
        val other = "org.example.other"
        val store = store(record(vitals), record(other))
        store.accept(vitals, OpenLinkPlans((1..8).map { OpenLinkPlan("P$it", goal) }))
        store.accept(other, plans("P1", "Extra"))

        // Apps in the order of their package names, a name once, and no more than eight.
        assertEquals(listOf("P1", "Extra") + (2..7).map { "P$it" }, store.current().map { it.name })
    }
}
