package tech.mmarca.openwatch.devices.huawei

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A dictionary class over P2P: pinged, asked batch by batch, every answer acknowledged. */
class HuaweiDictionarySyncTest {

    private val identity = HuaweiIdentity("0123456789ABCDEF0123456789ABCDEF", "FF:FF:FF:12:34:56", "Pixel")

    private suspend fun <T> session(band: FakeHuaweiBand, body: suspend (HuaweiDictionarySync) -> T): T = band.withHuaweiLink { link ->
        HuaweiHandshake(link, identity, band.address, null, true).run()
        body(HuaweiDictionarySync(HuaweiP2P(link)))
    }

    private val hrv = (0 until 5).map { FakeDictionaryEntry(1_000L + it * 100, 1_050L + it * 100, mapOf(HuaweiDictionarySync.HRV_RMSSD to 40.0 + it)) }

    @Test
    fun `every entry comes, batch by batch, until a batch is empty`() = runTest {
        val band = FakeHuaweiBand().apply { answerDictionary(mapOf(HuaweiDictionarySync.HRV_CLASS to hrv)) }

        val entries = session(band) { sync ->
            assertTrue(sync.available())
            sync.entries(HuaweiDictionarySync.HRV_CLASS, 0, 10_000)
        }

        assertEquals(listOf(40.0, 41.0, 42.0, 43.0, 44.0), entries.map { it.numbers[HuaweiDictionarySync.HRV_RMSSD] })
        val requests = band.received.mapNotNull { HuaweiP2P.parse(it.tlv()) }.filter { it.command == HuaweiP2P.DATA }
        assertEquals(4, requests.size)
        // Each request starts just after the newest entry taken: its end or change, not its start.
        assertEquals(listOf(0L, 1_151L, 1_351L, 1_451L), requests.map { HuaweiTlv.parse(it.data!!, 1).long(0x05) })
        assertEquals(HuaweiDictionarySync.MODULE, requests.first().source)
        assertEquals(HuaweiDictionarySync.PACKAGE, requests.first().destination)
        // Each batch the band sent is acknowledged as taken.
        assertEquals(4, band.received.mapNotNull { HuaweiP2P.parse(it.tlv()) }.count { it.command == HuaweiP2P.ACK && it.code == HuaweiP2P.ACCEPTED })
    }

    @Test
    fun `a value sent as a float of four bytes reads as one sent as a double`() = runTest {
        val altitude = listOf(
            FakeDictionaryEntry(1_000, 1_000, mapOf(HuaweiDictionarySync.ALTITUDE_METRES to 657.25)),
            FakeDictionaryEntry(2_000, 2_000, mapOf(HuaweiDictionarySync.ALTITUDE_METRES to 661.5), asFloats = true),
        )
        val band = FakeHuaweiBand().apply { answerDictionary(mapOf(HuaweiDictionarySync.ALTITUDE_CLASS to altitude)) }

        val entries = session(band) { it.entries(HuaweiDictionarySync.ALTITUDE_CLASS, 0, 10_000) }

        assertEquals(listOf(657.25, 661.5), entries.map { it.numbers[HuaweiDictionarySync.ALTITUDE_METRES] })
    }

    @Test
    fun `a batch the band takes its time over is waited for, and each is handed over as it comes`() = runTest {
        val held = mutableListOf<() -> Unit>()
        val band = FakeHuaweiBand().apply { answerDictionary(mapOf(HuaweiDictionarySync.HRV_CLASS to hrv), held = held) }
        val batches = ArrayList<Int>()

        val answered = session(band) { sync ->
            coroutineScope {
                // Longer than a request's usual wait of five seconds, as a band with a month of altitudes takes.
                val sending = launch {
                    while (true) {
                        delay(12_000)
                        held.removeFirstOrNull()?.invoke()
                    }
                }
                sync.batches(HuaweiDictionarySync.HRV_CLASS, 0, 10_000) { batches += it.size }.also { sending.cancel() }
            }
        }

        assertTrue(answered)
        assertEquals(listOf(2, 2, 1), batches)
    }

    @Test
    fun `a band that goes silent part-way leaves what came, and says so`() = runTest {
        val band = FakeHuaweiBand().apply { answerDictionary(mapOf(HuaweiDictionarySync.HRV_CLASS to hrv), silentAfter = 1) }
        val taken = ArrayList<HuaweiDictionaryEntry>()

        val answered = session(band) { sync -> sync.batches(HuaweiDictionarySync.HRV_CLASS, 0, 10_000) { taken += it } }

        assertFalse(answered)
        assertEquals(listOf(40.0, 41.0), taken.map { it.numbers[HuaweiDictionarySync.HRV_RMSSD] })
    }

    @Test
    fun `a band whose file-sync app does not listen is not asked`() = runTest {
        val band = FakeHuaweiBand().apply { answerDictionary(emptyMap(), listening = false) }

        assertFalse(session(band) { it.available() })
    }

    @Test
    fun `a cuff's reading reads as the watch lays it out, its class in four bytes, no end and flags of its own`() {
        // The layout a WATCH D3 answers in; the figures are made up.
        val at = 1_766_000_000_000L
        val answer = byteArrayOf(1) + huaweiTlv {
            int(0x01, 1)
            int(0x02, HuaweiDictionarySync.BLOOD_PRESSURE_CLASS)
            child(0x83) {
                child(0x84) {
                    long(0x05, at)
                    long(0x0C, at)
                    child(0x87) {
                        for ((id, value) in listOf(2006 to 124.0, 2007 to 79.0, 10_002_537 to 66.0, 10_002_789 to 1.0, 10_002_462 to 4096.0)) {
                            child(0x88) {
                                int(0x09, id)
                                long(0x0A, java.lang.Double.doubleToLongBits(value))
                            }
                        }
                    }
                }
            }
        }.encode()

        val entry = HuaweiDictionarySync.parse(answer, HuaweiDictionarySync.BLOOD_PRESSURE_CLASS)!!.single()

        assertEquals(listOf(at, at, at), listOf(entry.startMillis, entry.endMillis, entry.modifiedMillis))
        assertEquals(124.0, entry.numbers[HuaweiDictionarySync.BLOOD_PRESSURE_SYSTOLIC])
        assertEquals(79.0, entry.numbers[HuaweiDictionarySync.BLOOD_PRESSURE_DIASTOLIC])
        assertEquals(66.0, entry.numbers[HuaweiDictionarySync.BLOOD_PRESSURE_PULSE])
    }

    @Test
    fun `the class goes as few bytes as hold it`() {
        assertEquals("07A1EC", HuaweiDictionarySync.minimal(500_204).huaweiHex())
        assertEquals("0C", HuaweiDictionarySync.minimal(12).huaweiHex())
    }
}
