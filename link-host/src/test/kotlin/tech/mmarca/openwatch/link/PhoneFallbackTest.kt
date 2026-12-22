package tech.mmarca.openwatch.link

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openlink.OpenLinkLiveMetrics
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPhase

class PhoneFallbackTest {

    private fun fix(t: Long, lat: Double, lon: Double = 10.0, alt: Double? = null, acc: Float? = 5f, speed: Float? = null) =
        PhoneFix(t, lat, lon, alt, acc, speed)

    // ~111.2 m per 0.001 degree of latitude.
    private fun north(metersApprox: Int) = 48.0 + metersApprox / 111_195.0

    // --- the rule

    @Test
    fun `the phone takes over only after the grace of silence, while recording`() {
        val rule = PhoneFallbackRule(graceMillis = 120_000)
        val rec = RecordedWorkoutPhase.RECORDING
        assertEquals(PhoneFallbackRule.Step.NONE, rule.observe(0, reachable = true, rec))
        assertEquals(PhoneFallbackRule.Step.NONE, rule.observe(60_000, reachable = false, rec))
        assertEquals(PhoneFallbackRule.Step.NONE, rule.observe(119_999, reachable = false, rec))
        assertEquals(PhoneFallbackRule.Step.ENGAGE, rule.observe(120_000, reachable = false, rec))
        assertEquals(0L, rule.silentSince)
        assertEquals(PhoneFallbackRule.Step.NONE, rule.observe(180_000, reachable = false, rec))
    }

    @Test
    fun `a pause is the wearer's own and is never taken over`() {
        val rule = PhoneFallbackRule(graceMillis = 1_000)
        rule.observe(0, true, RecordedWorkoutPhase.PAUSED)
        assertEquals(PhoneFallbackRule.Step.NONE, rule.observe(10_000, false, RecordedWorkoutPhase.PAUSED))
    }

    @Test
    fun `the watch answering again gives the workout back, once`() {
        val rule = PhoneFallbackRule(graceMillis = 1_000)
        rule.observe(0, true, RecordedWorkoutPhase.RECORDING)
        rule.observe(5_000, false, RecordedWorkoutPhase.RECORDING)
        assertEquals(PhoneFallbackRule.Step.RELEASE, rule.observe(6_000, true, RecordedWorkoutPhase.RECORDING))
        assertEquals(PhoneFallbackRule.Step.NONE, rule.observe(7_000, true, RecordedWorkoutPhase.RECORDING))
    }

    @Test
    fun `a takeover that failed is tried again at the next silent answer`() {
        val rule = PhoneFallbackRule(graceMillis = 1_000)
        rule.observe(0, true, RecordedWorkoutPhase.RECORDING)
        assertEquals(PhoneFallbackRule.Step.ENGAGE, rule.observe(2_000, false, RecordedWorkoutPhase.RECORDING))
        rule.engageFailed()
        assertEquals(PhoneFallbackRule.Step.ENGAGE, rule.observe(3_000, false, RecordedWorkoutPhase.RECORDING))
    }

    @Test
    fun `a workout never heard from counts its silence from the first look`() {
        val rule = PhoneFallbackRule(graceMillis = 1_000)
        assertEquals(PhoneFallbackRule.Step.NONE, rule.observe(500, false, RecordedWorkoutPhase.RECORDING))
        assertEquals(PhoneFallbackRule.Step.NONE, rule.observe(1_000, false, RecordedWorkoutPhase.RECORDING))
        assertEquals(PhoneFallbackRule.Step.ENGAGE, rule.observe(1_500, false, RecordedWorkoutPhase.RECORDING))
    }

    // --- the track

    @Test
    fun `distance adds up along the fixes and a phone lying still does not walk`() {
        val track = PhoneTrack().apply { begin(0) }
        assertTrue(track.add(fix(0, north(0))))
        assertTrue(track.add(fix(10_000, north(100))))
        assertTrue(track.add(fix(20_000, north(100) + 0.000005))) // ~0.5 m: below the step
        assertTrue(track.add(fix(30_000, north(200))))
        val figures = track.figures(30_000)
        assertTrue(figures.distanceMeters in 198..202)
        assertEquals(30, figures.elapsedSeconds)
        assertEquals(4, figures.fixCount)
    }

    @Test
    fun `an inaccurate fix, one back in time and one that jumped are dropped`() {
        val track = PhoneTrack().apply { begin(0) }
        track.add(fix(1_000, north(0)))
        assertFalse(track.add(fix(2_000, north(10), acc = 200f)))
        assertFalse(track.add(fix(500, north(10))))
        assertFalse(track.add(fix(3_000, north(5_000)))) // 5 km in two seconds
        assertTrue(track.add(fix(12_000, north(60))))
        assertEquals(2, track.figures(12_000).fixCount)
    }

    @Test
    fun `ascent counts the climb past the hysteresis only`() {
        val track = PhoneTrack().apply { begin(0) }
        listOf(100.0, 101.0, 99.5, 104.0, 110.0, 105.0, 109.0).forEachIndexed { i, a ->
            track.add(fix(i * 10_000L, north(i * 30), alt = a))
        }
        // 100 -> 104 (+4), 104 -> 110 (+6), 110 -> 105 (down), 105 -> 109 (+4): 14
        assertEquals(14, track.figures(60_000).ascentMeters)
        assertEquals(109, track.figures(60_000).altitudeMeters)
    }

    @Test
    fun `a second segment does not bridge the stretch between`() {
        val track = PhoneTrack()
        track.begin(0)
        track.add(fix(0, north(0)))
        track.add(fix(10_000, north(50)))
        track.end(10_000)
        track.begin(100_000)
        track.add(fix(100_000, north(10_000)))
        track.add(fix(110_000, north(10_050)))
        val figures = track.figures(110_000)
        assertTrue(figures.distanceMeters in 98..102)
        assertEquals(20, figures.elapsedSeconds)
    }

    @Test
    fun `nothing is added without an open segment, and speed goes stale`() {
        val track = PhoneTrack()
        assertFalse(track.add(fix(0, north(0))))
        track.begin(0)
        track.add(fix(1_000, north(0), speed = 3f))
        assertEquals(3.0, track.figures(2_000).speedMetersPerSecond!!, 0.001)
        assertNull(track.figures(100_000).speedMetersPerSecond)
    }

    // --- the merge

    @Test
    fun `the phone's stretch comes on top of the watch's, without a heart rate`() {
        val watch = OpenLinkLiveMetrics(elapsedSeconds = 600, heartRateBpm = 150, zone = 3, distanceMeters = 2_000, stepIndex = 2, lapCount = 1)
        val phone = PhoneTrackFigures(elapsedSeconds = 300, distanceMeters = 800, ascentMeters = 5, speedMetersPerSecond = 2.5, altitudeMeters = 120, fixCount = 40)
        val merged = PhoneGapMerge.merge(watch, phone, nowMillis = 1_000)
        assertEquals(900, merged.elapsedSeconds)
        assertEquals(2_800, merged.distanceMeters)
        assertEquals(25, merged.speedDmPerSecond)
        assertEquals(120, merged.altitudeMeters)
        assertNull(merged.heartRateBpm)
        assertNull(merged.zone)
        assertNull(merged.stepIndex)
        assertEquals(1, merged.lapCount)
    }

    @Test
    fun `with no watch figures the phone's alone are the workout`() {
        val phone = PhoneTrackFigures(60, 100, 0, null, null, 5)
        val merged = PhoneGapMerge.merge(null, phone, 0)
        assertEquals(60, merged.elapsedSeconds)
        assertEquals(100, merged.distanceMeters)
        assertNull(merged.speedDmPerSecond)
        assertNull(merged.altitudeMeters)
    }

    // --- the session

    private class FakeSource(var result: PhoneLocationSource.Start = PhoneLocationSource.Start.STARTED) : PhoneLocationSource {
        var starts = 0
        var stops = 0
        var onFix: ((PhoneFix) -> Unit)? = null
        var onFailed: (() -> Unit)? = null
        override fun start(onFix: (PhoneFix) -> Unit, onFailed: () -> Unit): PhoneLocationSource.Start {
            starts++
            this.onFix = onFix
            this.onFailed = onFailed
            return result
        }
        override fun stop() { stops++ }
    }

    @Test
    fun `a session engages, publishes merged figures, and gives back when the watch is reachable`() {
        var now = 0L
        val source = FakeSource()
        val out = mutableListOf<OpenLinkLiveMetrics>()
        val session = PhoneFallbackSession(source, { now }, { out += it }, PhoneFallbackRule(1_000), publishEveryMillis = 0)
        session.watchSaid(OpenLinkLiveMetrics(elapsedSeconds = 100, heartRateBpm = 140, distanceMeters = 500))
        assertEquals(PhoneFallbackSession.Tick.NONE, session.tick(true, RecordedWorkoutPhase.RECORDING))
        now = 5_000
        assertEquals(PhoneFallbackSession.Tick.ENGAGED, session.tick(false, RecordedWorkoutPhase.RECORDING))
        assertEquals(1, source.starts)
        now = 6_000
        source.onFix!!(fix(now, north(0)))
        now = 16_000
        source.onFix!!(fix(now, north(100)))
        assertTrue(session.hasTrack)
        val last = out.last()
        assertTrue(last.distanceMeters!! in 598..602)
        assertNull(last.heartRateBpm)
        now = 20_000
        assertEquals(PhoneFallbackSession.Tick.RELEASED, session.tick(true, RecordedWorkoutPhase.RECORDING))
        assertEquals(1, source.stops)
        assertFalse(session.hasTrack)
    }

    @Test
    fun `a source that cannot start leaves no track and is asked again`() {
        var now = 0L
        val source = FakeSource(PhoneLocationSource.Start.NO_PERMISSION)
        val session = PhoneFallbackSession(source, { now }, {}, PhoneFallbackRule(1_000))
        session.tick(true, RecordedWorkoutPhase.RECORDING)
        now = 2_000
        assertEquals(PhoneFallbackSession.Tick.FAILED, session.tick(false, RecordedWorkoutPhase.RECORDING))
        now = 3_000
        assertEquals(PhoneFallbackSession.Tick.FAILED, session.tick(false, RecordedWorkoutPhase.RECORDING))
        assertEquals(2, source.starts)
        assertFalse(session.hasTrack)
        session.release()
        assertEquals(0, source.stops)
    }

    @Test
    fun `release closes the phone's time, the track stays for the final figures`() {
        var now = 0L
        val source = FakeSource()
        val session = PhoneFallbackSession(source, { now }, {}, PhoneFallbackRule(1_000), publishEveryMillis = 0)
        session.tick(true, RecordedWorkoutPhase.RECORDING)
        now = 2_000
        session.tick(false, RecordedWorkoutPhase.RECORDING)
        source.onFix!!(fix(now, north(0)))
        now = 12_000
        source.onFix!!(fix(now, north(50)))
        session.release()
        now = 500_000
        assertEquals(12, session.mergedNow()!!.elapsedSeconds)
        assertEquals(1, source.stops)
    }
}
