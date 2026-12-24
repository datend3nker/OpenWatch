package tech.mmarca.openwatch.devices.huawei

import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A serial channel that does not open is a band out of reach, whatever the socket threw. */
class HuaweiRadioConnectTest {

    @Test
    fun `a connect the socket fails is a band out of reach, not the socket's own exception`() = runTest {
        val refused = IOException("read failed, socket might closed or timeout, read ret: -1")
        var closed = 0

        try {
            connectWithin(StandardTestDispatcher(testScheduler), millis = 20_000, connect = { throw refused }, close = { closed++ })
            fail("a failed connect went through")
        } catch (error: HuaweiUnreachableException) {
            assertEquals("the serial channel did not open", error.message)
        }

        assertEquals(1, closed)
    }

    @Test
    fun `a connect that does not end in time is closed, and a band out of reach`() = runTest {
        val closed = CountDownLatch(1)

        try {
            connectWithin(
                // A real thread, which the test's clock does not wait for: the time runs out first.
                Dispatchers.IO,
                millis = 20_000,
                // As a socket does: blocked until it is closed, then it throws.
                connect = {
                    closed.await()
                    throw IOException("socket closed")
                },
                close = { closed.countDown() },
            )
            fail("a connect that never ended went through")
        } catch (error: HuaweiUnreachableException) {
            assertEquals("the band did not answer", error.message)
        }

        assertEquals(0, closed.count)
    }

    @Test
    fun `a connect that goes through closes nothing`() = runTest {
        var connected = false
        var closed = false

        connectWithin(StandardTestDispatcher(testScheduler), millis = 20_000, connect = { connected = true }, close = { closed = true })

        assertTrue(connected)
        assertEquals(false, closed)
    }
}
