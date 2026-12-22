package tech.mmarca.openwatch.wear

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tech.mmarca.openwatch.wearlink.HeartRateInterval
import tech.mmarca.openwatch.wearlink.WearLinkStartProfile

class StartProfileZonesTest {

    private val prefs = WatchPreferences(
        heartRateDay = HeartRateInterval.EVERY_10_SECONDS,
        heartRateSource = MeasurementSource.RAW_SENSOR,
        hrvSource = MeasurementSource.RAW_SENSOR,
        syncedSleepHold = false,
        skinTemperature = false,
        spo2AtNight = false,
        maxHeartRate = 190,
        restingHeartRate = 50,
    )

    @Test
    fun `without a profile the zones are the watch's own`() {
        assertEquals(prefs.zoneBasis(), StartProfileZones.basis(prefs, null))
        assertEquals(prefs.zoneBasis()!!.boundsBpm, StartProfileZones.bounds(prefs, null))
        assertEquals(emptyList<Int>(), StartProfileZones.bounds(prefs.copy(maxHeartRate = null), null))
    }

    @Test
    fun `the profile's maximum is used with the watch's resting rate and its bounds when it has all five`() {
        val max = WearLinkStartProfile(maxHeartRateBpm = 170)
        assertEquals(170, StartProfileZones.basis(prefs, max)!!.maxBpm)
        assertEquals(50, StartProfileZones.basis(prefs, max)!!.restingBpm)
        assertEquals(StartProfileZones.basis(prefs, max)!!.boundsBpm, StartProfileZones.bounds(prefs, max))

        val five = WearLinkStartProfile(null, listOf(100, 120, 140, 160, 175))
        assertEquals(prefs.zoneBasis(), StartProfileZones.basis(prefs, five))
        assertEquals(listOf(100, 120, 140, 160, 175), StartProfileZones.bounds(prefs, five))
        // Fewer than five bounds do not name the zones: the basis gives them.
        assertEquals(prefs.zoneBasis()!!.boundsBpm, StartProfileZones.bounds(prefs, WearLinkStartProfile(null, listOf(100, 120, 140, 160))))
    }

    @Test
    fun `a profile reaches a watch without any maximum of its own and the settings stay as they were`() {
        val bare = prefs.copy(maxHeartRate = null)
        assertNull(StartProfileZones.basis(bare, null))
        assertEquals(180, StartProfileZones.basis(bare, WearLinkStartProfile(maxHeartRateBpm = 180))!!.maxBpm)
        assertNull(bare.maxHeartRate)
    }
}
