package tech.mmarca.openwatch.wear

import java.time.LocalDate
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import tech.mmarca.openwatch.wearlink.DaySummary

class SkinVariationTest {

    private val today = LocalDate.of(2026, 11, 27)
    private val locale = Locale.getDefault()

    @Before
    fun english() = Locale.setDefault(Locale.US)

    @After
    fun restore() = Locale.setDefault(locale)

    private fun day(date: LocalDate, delta100: Int? = null, needed: Int? = null) =
        date.toEpochDay() to DaySummary(date.toEpochDay(), skinDelta100 = delta100, skinNightsNeeded = needed)

    @Test
    fun `no day from the phone, or one without a skin night, is no reading`() {
        assertEquals(SkinVariation.Status.NoNight, SkinVariation.status(emptyMap(), today))
        assertEquals(SkinVariation.Status.NoNight, SkinVariation.status(mapOf(day(today)), today))
        // Yesterday's variation is not this morning's.
        assertEquals(SkinVariation.Status.NoNight, SkinVariation.status(mapOf(day(today.minusDays(1), delta100 = 20)), today))
    }

    @Test
    fun `before the phone's baseline, the nights it still needs`() {
        assertEquals(SkinVariation.Status.Building(nightsNeeded = 2), SkinVariation.status(mapOf(day(today, needed = 2)), today))
    }

    @Test
    fun `this morning's variation is the phone's, with the week's nights as it sent them`() {
        val days = mapOf(day(today, delta100 = 34), day(today.minusDays(1), delta100 = -12), day(today.minusDays(3), needed = 1))
        val status = SkinVariation.status(days, today) as SkinVariation.Status.Delta
        assertEquals(0.34, status.celsius, 1e-9)
        assertEquals((6 downTo 0).map { today.minusDays(it.toLong()) }, status.week.map { it.first })
        assertEquals(listOf(null, null, null, null, null, -0.12, 0.34), status.week.map { it.second })
    }

    @Test
    fun `deltas are signed, one decimal, Fahrenheit without the offset`() {
        assertEquals("+0.3°", SkinVariation.formatDelta(0.25, UnitSystem.METRIC))
        assertEquals("−0.1°", SkinVariation.formatDelta(-0.1, UnitSystem.METRIC))
        assertEquals("0.0°", SkinVariation.formatDelta(0.01, UnitSystem.METRIC))
        assertEquals("+0.2°", SkinVariation.formatDelta(0.1, UnitSystem.IMPERIAL))
    }

    @Test
    fun `the decimal mark is the locale's`() {
        Locale.setDefault(Locale.GERMANY)
        assertEquals("+0,3°", SkinVariation.formatDelta(0.25, UnitSystem.METRIC))
    }
}
