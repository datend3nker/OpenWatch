package tech.mmarca.openwatch.link

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Test
import tech.mmarca.openlink.OpenLink
import tech.mmarca.openlink.OpenLinkSleepNight
import tech.mmarca.openlink.OpenLinkSleepNights
import tech.mmarca.openlink.OpenLinkTrust
import tech.mmarca.openlink.host.OpenLinkClientRecord
import tech.mmarca.openwatch.devices.FakeSharedPreferences
import tech.mmarca.openwatch.devices.core.SharedSleepNight

class LinkSleepNightsStoreTest {

    private val prefs = FakeSharedPreferences()
    private val vitals = "tech.mmarca.openvitals"

    private fun record(pkg: String, trust: OpenLinkTrust = OpenLinkTrust.TRUSTED, capabilities: Set<String> = setOf(OpenLink.CAPABILITY_SLEEP)) =
        OpenLinkClientRecord(pkg, "sig", trust, capabilities)

    private fun store(vararg records: OpenLinkClientRecord) = LinkSleepNightsStore(prefs, MutableStateFlow(records.toList()))
    private fun nights(vararg n: OpenLinkSleepNight) = OpenLinkSleepNights(n.toList())

    private val night = OpenLinkSleepNight(20_000, asleepMinutes = 450, remMinutes = 90, bedStartMinute = 1320, bedEndMinute = 400)

    @Test
    fun `nights survive a restart with their unknown figures unknown`() {
        store(record(vitals)).accept(vitals, nights(night))

        val shared = store(record(vitals)).current()
        assertEquals(SharedSleepNight(20_000, asleepMinutes = 450, remMinutes = 90, bedStartMinute = 1320, bedEndMinute = 400), shared[20_000])
        assertEquals(null, shared.getValue(20_000).lightMinutes)
    }

    @Test
    fun `a list replaces the last one and an empty list removes it`() {
        val store = store(record(vitals))
        store.accept(vitals, nights(night))
        store.accept(vitals, nights(night.copy(epochDay = 20_001)))
        assertEquals(setOf(20_001L), store.current().keys)

        store.accept(vitals, OpenLinkSleepNights.EMPTY)
        assertEquals(emptyMap<Long, SharedSleepNight>(), store.current())
    }

    @Test
    fun `nights go with the permission`() {
        store(record(vitals)).accept(vitals, nights(night))

        assertEquals(emptyMap<Long, SharedSleepNight>(), store(record(vitals, capabilities = emptySet())).current())
        assertEquals(emptyMap<Long, SharedSleepNight>(), store(record(vitals, OpenLinkTrust.BLOCKED)).current())
        assertEquals(emptyMap<Long, SharedSleepNight>(), store().current())
    }

    @Test
    fun `a revoked app's nights are gone for good, a regrant shows only what it shares afterwards`() {
        store(record(vitals)).accept(vitals, nights(night))
        assertEquals(emptyMap<Long, SharedSleepNight>(), store(record(vitals, capabilities = emptySet())).current())

        assertEquals(emptyMap<Long, SharedSleepNight>(), store(record(vitals)).current())
        assertEquals(null, prefs.getString(vitals, null))
    }
}
