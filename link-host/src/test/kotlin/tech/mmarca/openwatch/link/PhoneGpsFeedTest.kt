package tech.mmarca.openwatch.link

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.devices.core.RecordedWorkoutFix
import tech.mmarca.openwatch.devices.core.RecordedWorkoutPort

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneGpsFeedTest {

    private class Source : PhoneLocationSource {
        var starts = 0
        var stops = 0
        var onFix: ((PhoneFix) -> Unit)? = null
        var onFailed: (() -> Unit)? = null
        override fun start(onFix: (PhoneFix) -> Unit, onFailed: () -> Unit): PhoneLocationSource.Start {
            starts++
            this.onFix = onFix
            this.onFailed = onFailed
            return PhoneLocationSource.Start.STARTED
        }
        override fun stop() { stops++ }
    }

    private val source = Source()
    private val sent = mutableListOf<List<RecordedWorkoutFix>>()
    private var arrives = true

    @Test
    fun `positions held over a break go out oldest first in batches, and old ones are dropped`() = runTest {
        val feed = PhoneGpsFeed(source, { currentTime }, backgroundScope, { true }, { if (arrives) sent.add(it); arrives })
        feed.start()
        arrives = false
        repeat(40) {
            source.onFix!!(PhoneFix(currentTime, 48.0, 10.0))
            advanceTimeBy(1_000)
        }
        arrives = true
        repeat(15) {
            source.onFix!!(PhoneFix(currentTime, 48.0, 10.0))
            advanceTimeBy(1_000)
        }

        assertTrue(sent.all { it.size <= RecordedWorkoutPort.MAX_PHONE_FIXES })
        val ages = sent.flatten().map { it.ageMillis }
        assertTrue(ages.all { it <= PhoneGpsFeed.MAX_AGE_MILLIS })
        sent.forEach { batch -> assertEquals(batch.map { it.ageMillis }.sortedDescending(), batch.map { it.ageMillis }) }
        assertTrue(ages.isNotEmpty())
    }

    @Test
    fun `switched off it stops listening`() = runTest {
        var enabled = true
        val feed = PhoneGpsFeed(source, { currentTime }, backgroundScope, { enabled }, { true })
        feed.start()
        advanceTimeBy(1)
        enabled = false
        source.onFix!!(PhoneFix(currentTime, 48.0, 10.0))
        advanceTimeBy(1)
        assertEquals(1, source.stops)
    }

    @Test
    fun `one service serves both users and stops with the last`() {
        val shared = SharedPhoneLocation(source as PhoneLocationSource)
        val first = shared.handle()
        val second = shared.handle()
        var heard = 0
        first.start({ heard++ }, {})
        second.start({ heard++ }, {})
        source.onFix!!(PhoneFix(0, 48.0, 10.0))
        assertEquals(1, source.starts)
        assertEquals(2, heard)
        first.stop()
        assertEquals(0, source.stops)
        second.stop()
        assertEquals(1, source.stops)
    }

    @Test
    fun `each user of the shared handle gets one of its own`() {
        val shared = SharedPhoneLocation(source as PhoneLocationSource).handle()
        val first = shared.own()
        val second = shared.own()
        var heard = 0
        first.start({ heard++ }, {})
        second.start({ heard++ }, {})
        first.stop()
        source.onFix!!(PhoneFix(0, 48.0, 10.0))
        assertEquals(1, heard)
        assertEquals(0, source.stops)
    }

    @Test
    fun `a service that fails tells every user`() {
        val shared = SharedPhoneLocation(source as PhoneLocationSource)
        var failed = 0
        shared.handle().start({}, { failed++ })
        shared.handle().start({}, { failed++ })
        source.onFailed!!()
        assertEquals(2, failed)
        assertEquals(1, source.stops)
    }
}
