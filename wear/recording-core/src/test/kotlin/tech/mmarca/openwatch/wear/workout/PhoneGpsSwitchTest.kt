package tech.mmarca.openwatch.wear.workout

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneGpsSwitchTest {

    private val switch = PhoneGpsSwitch(0)

    /** A phone moving north about 3 m a second, fed every second from [from] to [to]. */
    private fun feed(from: Long, to: Long, moving: Boolean = true, steps: (Long) -> Long = { 0 }) {
        var at = from
        while (at <= to) {
            switch.onPhoneFix(at, 48.0 + if (moving) at * 3e-8 else 0.0, 10.0, steps(at))
            switch.update(at)
            at += 1_000
        }
    }

    @Test
    fun `the watch keeps its gps until it had a position and the phone fed steadily`() {
        feed(1_000, 20_000)
        assertTrue(switch.ownGpsOn)
        switch.onOwnFix(21_000)
        feed(21_000, 22_000)
        assertFalse(switch.ownGpsOn)
    }

    @Test
    fun `without a position of its own it waits out the warm up`() {
        feed(1_000, 60_000)
        assertTrue(switch.ownGpsOn)
        feed(61_000, 91_000)
        assertFalse(switch.ownGpsOn)
    }

    @Test
    fun `silence gives the watch its gps back, and it takes a steady feed to go off again`() {
        switch.onOwnFix(0)
        feed(1_000, 20_000)
        assertFalse(switch.ownGpsOn)
        switch.update(40_000)
        assertTrue(switch.ownGpsOn)
        feed(41_000, 50_000)
        assertTrue(switch.ownGpsOn)
        feed(51_000, 60_000)
        assertFalse(switch.ownGpsOn)
    }

    @Test
    fun `positions held over a break do not count as a steady feed`() {
        switch.onOwnFix(0)
        feed(1_000, 20_000)
        switch.update(32_000)
        assertTrue(switch.ownGpsOn)
        for (at in 21_000L..26_000L step 1_000) switch.onPhoneFix(at, 48.001, 10.0, 0)
        switch.update(35_000)
        assertTrue(switch.ownGpsOn)
    }

    @Test
    fun `a refused subscription is asked again, not every tick`() {
        assertTrue(switch.shouldSubscribe(1_000))
        assertFalse(switch.shouldSubscribe(2_000))
        assertTrue(switch.shouldSubscribe(1_000 + PhoneGpsSwitch.RETRY_MILLIS))
        switch.subscribed = true
        assertFalse(switch.shouldSubscribe(60_000))
    }

    @Test
    fun `no position of the phone changes nothing`() {
        assertFalse(switch.update(1_000_000))
        assertTrue(switch.ownGpsOn)
    }

    @Test
    fun `a phone left behind while the wearer walks on is not believed again`() {
        switch.onOwnFix(0)
        feed(1_000, 30_000, moving = false)
        assertFalse(switch.ownGpsOn)
        feed(31_000, 130_000, moving = false, steps = { it / 500 })
        assertTrue(switch.ownGpsOn)
        feed(131_000, 200_000)
        assertTrue(switch.ownGpsOn)
    }

    @Test
    fun `own positions are used while they come, the phone's otherwise`() {
        assertTrue(switch.onPhoneFix(1_000, 48.0, 10.0, 0))
        switch.onOwnFix(2_000)
        assertFalse(switch.onPhoneFix(3_000, 48.0, 10.0, 0))
        assertTrue(switch.onPhoneFix(9_000, 48.0, 10.0, 0))
    }
}
