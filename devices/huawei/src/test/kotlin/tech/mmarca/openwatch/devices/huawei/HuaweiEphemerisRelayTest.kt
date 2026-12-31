package tech.mmarca.openwatch.devices.huawei

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** Satellite data served to a simulated watch that asks for it, as the vendor's app serves it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HuaweiEphemerisRelayTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val held = HuaweiHeldLinks()
    private val sessions = HuaweiSessions(radio, store, held)
    private val packages = HuaweiEphemerisStore(Files.createTempDirectory("ephemeris").toFile()) { null }
    private var now = 1_766_400_000_000L
    private val rtcm = ByteArray(700) { (it * 7).toByte() }
    private val extra = ByteArray(90) { 1 }

    /** OpenBridge, as installed or not, what it gives, and what it was asked for. */
    private var bridgeAnswer: HuaweiBridgeAgnss = HuaweiBridgeAgnss.Missing
    private var predictedAnswer: HuaweiBridgePredicted = HuaweiBridgePredicted.Missing
    private var predictedTakesMillis = 0L
    private val bridgeAsked = ArrayList<String>()
    private val bridge = object : HuaweiBridgeSatellites {
        override fun installed() = bridgeAnswer != HuaweiBridgeAgnss.Missing
        override suspend fun agnss() = bridgeAnswer.also { bridgeAsked += "agnss" }
        override suspend fun predicted(): HuaweiBridgePredicted {
            bridgeAsked += "predicted"
            delay(predictedTakesMillis)
            return predictedAnswer
        }
    }

    /** The kind the watch says it wants. */
    private var wanted = EphemerisPackages.AGNSS_TAG

    /** What the watch was sent of each file, put together from its units, and what it was answered. */
    private val units = ByteArrayOutputStream()
    private var status: Int? = null
    private val statuses = ArrayList<Int?>()

    private fun TestScope.dispatchers(): DispatcherProvider {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return object : DispatcherProvider {
            override val main = dispatcher
            override val mainImmediate = dispatcher
            override val io = dispatcher
            override val default = dispatcher
        }
    }

    private suspend fun TestScope.held(): Pair<FakeHuaweiBand, String> {
        radio.configure = { band ->
            band.commands[HuaweiEphemeris.SERVICE to HuaweiEphemeris.CONSULT] = {
                huaweiTlv { child(0x81) { byte(0x04, 30); byte(0x05, 3); string(0x06, wanted) } }
            }
            band.commands[HuaweiEphemeris.SERVICE to HuaweiEphemeris.STATUS] = { asked ->
                status = asked.byte(0x01)
                statuses += status
                huaweiTlv { int(0x7F, 100_000) }
            }
            band.rawReceived = { packet -> if (packet.isOf(HuaweiEphemeris.FILES, HuaweiEphemeris.UNIT)) units.write(packet.body, 1, packet.body.size - 1) }
        }
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val found = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI WATCH GT 4-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        val device = (onboard(found, "Watch") as HuaweiOnboardOutcome.Succeeded).device
        val relay = HuaweiEphemerisRelay(store, packages, bridge, backgroundScope, dispatchers()) { now }
        backgroundScope.launch {
            val responder = HuaweiBandResponder(registry, store, held, setOf(relay))
            sessions.hold(device, answer = { link -> responder.answer(device, link) }) { link ->
                held.put(device.id, link)
                responder.serve(device, link)
            }
        }
        runCurrent()
        return radio.sessions.last().first to device.id
    }

    private fun FakeHuaweiBand.ask() = push(HuaweiEphemeris.SERVICE, HuaweiEphemeris.OPERATION, huaweiTlv { child(0x81) { byte(0x02, 1); int(0x03, 1_766_400) } })

    private fun FakeHuaweiBand.last(commandId: Int) = received.last { it.isOf(HuaweiEphemeris.FILES, commandId) }.tlv()

    /** The satellite data's lines written since [mark], as the panel's details show them. */
    private fun logSince(mark: Long) = HuaweiLog.lines(since = mark).filter(::isSatelliteLogLine).joinToString("\n")

    private fun assertLogged(log: String, vararg steps: String) = steps.forEach { assertTrue(it, it in log) }

    @Test
    fun `a watch switched on is sent each file of the kind it asks for, part by part, as the vendor's app sends them`() = runTest {
        packages.keep(EphemerisPackages.zip(now - 600_000, mapOf("HW_AGNSS_RTCM_33" to rtcm, "HW_PGNSS_EXTRA" to extra)))
        val (band, id) = held()
        store.putSendsEphemeris(id, true)

        band.ask()
        runCurrent()
        assertEquals(100_000, band.received.last { it.isOf(HuaweiEphemeris.SERVICE, HuaweiEphemeris.OPERATION) }.tlv().int(0x7F))
        assertEquals(HuaweiEphemeris.READY, status)
        assertEquals("${EphemerisPackages.AGNSS_TAG} v3", store.ephemerisAsked(id)!!.second)

        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.LIST, huaweiTlv { byte(0x02, 1) })
        runCurrent()
        assertEquals("HW_AGNSS_RTCM_33;HW_PGNSS_EXTRA", band.last(HuaweiEphemeris.LIST).string(0x01))
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.TERMS, huaweiTlv { string(0x01, "1.0"); short(0x03, 256); int(0x04, 512); byte(0x06, 1) })
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.FILE_INFO, huaweiTlv { string(0x01, "HW_AGNSS_RTCM_33") })
        runCurrent()
        assertEquals(700, band.last(HuaweiEphemeris.FILE_INFO).int(0x02))
        assertEquals(HuaweiFrames.crc16(rtcm), band.last(HuaweiEphemeris.FILE_INFO).int(0x03))
        for (offset in listOf(0, 512)) {
            band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.PART, huaweiTlv { string(0x01, "HW_AGNSS_RTCM_33"); int(0x02, offset); int(0x03, 512) })
            runCurrent()
            assertEquals(offset, band.last(HuaweiEphemeris.PART).int(0x03))
        }
        assertArrayEquals(rtcm, units.toByteArray())
        assertTrue(band.last(HuaweiEphemeris.PART).string(0x02)!!.endsWith("HW_AGNSS_RTCM_33"))
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.DONE, huaweiTlv { byte(0x01, 1) })
        runCurrent()
        assertEquals(100_000, band.last(HuaweiEphemeris.DONE).int(0x7F))
    }

    @Test
    fun `a watch switched off, a package too old or of another kind are not sent, and the ask is noted`() = runTest {
        val (band, id) = held()
        val mark = HuaweiLog.mark()

        band.ask()
        runCurrent()
        assertTrue(band.received.none { it.isOf(HuaweiEphemeris.SERVICE, HuaweiEphemeris.OPERATION) })
        assertEquals(now, store.ephemerisAsked(id)!!.first)

        store.putSendsEphemeris(id, true)
        packages.keep(EphemerisPackages.zip(now - 3 * 3_600_000, mapOf("HW_AGNSS_RTCM_33" to rtcm)))
        band.ask()
        runCurrent()
        assertTrue(band.received.none { it.isOf(HuaweiEphemeris.SERVICE, HuaweiEphemeris.OPERATION) })

        packages.keep(EphemerisPackages.zip(now - 60_000, mapOf("HW_AGNSS_RTCM_33" to rtcm), version = 2))
        band.ask()
        runCurrent()
        assertEquals(HuaweiEphemeris.NONE, status)
        assertLogged(
            logSince(mark),
            "aGPS: not answered: switched off for this watch in OpenWatch",
            "aGPS: the imported package is 180 min old, too old to send",
            "aGPS: not answered: no fresh package imported and no OpenBridge installed",
            "aGPS: the imported package has no ${EphemerisPackages.AGNSS_TAG} v3",
            "aGPS: told the watch there is none (it answered 100000)",
        )
    }

    @Test
    fun `what the watch sends that is not answered is written down for the report`() = runTest {
        val (band, id) = held()
        store.putSendsEphemeris(id, true)
        val mark = HuaweiLog.mark()

        band.push(HuaweiEphemeris.SERVICE, HuaweiEphemeris.OPERATION, huaweiTlv { child(0x81) { byte(0x02, 2); int(0x03, 1_766_400) } })
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.LIST, huaweiTlv { byte(0x02, 1) })
        band.push(HuaweiEphemeris.SERVICE, HuaweiEphemeris.CONSULT, huaweiTlv { child(0x81) { byte(0x05, 3) } })
        runCurrent()

        assertTrue(band.received.none { it.serviceId == HuaweiEphemeris.SERVICE || it.serviceId == HuaweiEphemeris.FILES })
        assertLogged(
            logSince(mark),
            "aGPS: the watch asks, operation 2 [81{02:1,03:4}]",
            "aGPS: not a download, not answered",
            "aGPS: 1c/01 with no transfer under way, dropped [02:1]",
            "aGPS: 1f/02 not answered [81{05:1}]",
        )
    }

    @Test
    fun `with no package kept, the broadcast kind comes from OpenBridge, fresh, and only that kind`() = runTest {
        bridgeAnswer = HuaweiBridgeAgnss.Ready(rtcm, now - 60_000)
        val (band, id) = held()
        store.putSendsEphemeris(id, true)
        val mark = HuaweiLog.mark()

        band.ask()
        runCurrent()
        assertEquals(HuaweiEphemeris.READY, status)
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.LIST, huaweiTlv { byte(0x02, 1) })
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.TERMS, huaweiTlv { string(0x01, "1.0"); short(0x03, 256); int(0x04, 1_024); byte(0x06, 1) })
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.FILE_INFO, huaweiTlv { string(0x01, "HW_AGNSS_RTCM_33") })
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.PART, huaweiTlv { string(0x01, "HW_AGNSS_RTCM_33"); int(0x02, 0); int(0x03, 1_024) })
        runCurrent()
        assertEquals("HW_AGNSS_RTCM_33", band.last(HuaweiEphemeris.LIST).string(0x01))
        assertArrayEquals(rtcm, units.toByteArray())
        assertTrue(packages.bridge.value!!.first is HuaweiBridgeAgnss.Ready)
        // Each step a line, timed from the watch's question: what a wearer far away shares.
        assertLogged(
            logSince(mark),
            "aGPS: the watch asks, operation 1 [81{02:1,03:4}]",
            "aGPS: the watch wants ${EphemerisPackages.AGNSS_TAG} v3, word every 30 s, 0 ms after the watch asked",
            "aGPS: OpenBridge answered in 0 ms: a file of 700 byte(s), made 1 min ago",
            "aGPS: told the watch 1 file(s) are ready (it answered 100000)",
            "aGPS: the watch asks for the file list: 1 file(s)",
            "aGPS: the watch's terms: units of 256 byte(s), at most 1024 a part",
            "aGPS: the watch asks about HW_AGNSS_RTCM_33: 700 byte(s)",
            "aGPS: part from 0 of 700: 3 unit(s) sent",
            "out: 1c/04",
        )

        // A file older than half an hour, or OpenBridge switched off, gives the watch nothing.
        bridgeAnswer = HuaweiBridgeAgnss.Ready(rtcm, now - 40 * 60_000)
        band.ask()
        runCurrent()
        assertEquals(HuaweiEphemeris.NONE, status)
        status = null
        bridgeAnswer = HuaweiBridgeAgnss.Off
        band.ask()
        runCurrent()
        assertEquals(HuaweiEphemeris.NONE, status)
        assertEquals(HuaweiBridgeAgnss.Off, packages.bridge.value!!.first)
        assertLogged(
            logSince(mark),
            "aGPS: OpenBridge's file is 40 min old, too old to send",
            "aGPS: OpenBridge answered in 0 ms: its satellite data is switched off",
        )
    }

    @Test
    fun `the predicted orbits come from OpenBridge's set, each file in turn, and another kind is not asked of it`() = runTest {
        bridgeAnswer = HuaweiBridgeAgnss.Ready(rtcm, now - 60_000)
        val gps = ByteArray(1_500) { (it * 3).toByte() }
        predictedAnswer = HuaweiBridgePredicted.Ready(listOf("HW_PGNSS_GPS" to gps, "HW_PGNSS_EXTRA" to extra), now - 30 * 60_000, "20261223060319")
        wanted = PREDICTED_TAG
        val (band, id) = held()
        store.putSendsEphemeris(id, true)
        val mark = HuaweiLog.mark()

        band.ask()
        runCurrent()
        assertEquals(HuaweiEphemeris.READY, status)
        assertEquals(listOf("predicted"), bridgeAsked)
        band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.LIST, huaweiTlv { byte(0x02, 1) })
        runCurrent()
        assertEquals("HW_PGNSS_GPS;HW_PGNSS_EXTRA", band.last(HuaweiEphemeris.LIST).string(0x01))
        for ((name, bytes) in listOf("HW_PGNSS_GPS" to gps, "HW_PGNSS_EXTRA" to extra)) {
            units.reset()
            // The watch says its terms again before each file.
            band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.TERMS, huaweiTlv { string(0x01, "1.0"); short(0x03, 256); int(0x04, 1_024); byte(0x06, 1) })
            band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.FILE_INFO, huaweiTlv { string(0x01, name) })
            var offset = 0
            while (offset < bytes.size) {
                band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.PART, huaweiTlv { string(0x01, name); int(0x02, offset); int(0x03, 1_024) })
                offset += 1_024
            }
            runCurrent()
            assertArrayEquals(bytes, units.toByteArray())
            band.push(HuaweiEphemeris.FILES, HuaweiEphemeris.DONE, huaweiTlv { byte(0x01, 1) })
            runCurrent()
        }
        assertTrue(packages.predicted.value!!.first is HuaweiBridgePredicted.Ready)
        assertLogged(
            logSince(mark),
            "aGPS: the watch wants $PREDICTED_TAG v3, word every 30 s",
            "aGPS: OpenBridge answered in 0 ms: 2 predicted file(s), 1590 byte(s), made 30 min ago from Huawei's file 20261223060319",
            "aGPS: told the watch 2 file(s) are ready (it answered 100000)",
            "aGPS: file 2 of 2 sent (result 1)",
        )

        // OpenBridge's set switched off, or too old, or OpenBridge too old to make one: none, and the panel told.
        for (answer in listOf(HuaweiBridgePredicted.Off, HuaweiBridgePredicted.Old)) {
            predictedAnswer = answer
            status = null
            now += 60_000
            band.ask()
            runCurrent()
            assertEquals(HuaweiEphemeris.NONE, status)
            assertEquals(answer, packages.predicted.value!!.first)
        }
        now += 60_000
        predictedAnswer = HuaweiBridgePredicted.Ready(listOf("HW_PGNSS_GPS" to gps), now - 3 * 3_600_000, "20261223060319")
        band.ask()
        runCurrent()

        // The seven-day kind, and a kind OpenBridge does not make, are answered at once, OpenBridge not asked.
        bridgeAsked.clear()
        for (kind in listOf("$PREDICTED_TAG;SEVEN", "com.huawei.higeo_dataModule_PGNSSConfig?type=HW_EE/HW_PRECSION_ION")) {
            wanted = kind
            status = null
            now += 60_000
            band.ask()
            runCurrent()
            assertEquals(HuaweiEphemeris.NONE, status)
        }
        assertEquals(emptyList<String>(), bridgeAsked)
        assertLogged(
            logSince(mark),
            "aGPS: OpenBridge answered in 0 ms: its predicted orbits are switched off",
            "aGPS: OpenBridge answered in 0 ms: it is too old to make predicted orbits",
            "aGPS: OpenBridge's predicted orbits are 180 min old, too old to send",
            "aGPS: OpenBridge does not make $PREDICTED_TAG;SEVEN, not asked",
        )
    }

    @Test
    fun `a watch told there is none is heard out each time it asks again, and served once there is`() = runTest {
        bridgeAnswer = HuaweiBridgeAgnss.Ready(rtcm, now - 60_000)
        predictedAnswer = HuaweiBridgePredicted.Off
        wanted = PREDICTED_TAG
        val (band, id) = held()
        store.putSendsEphemeris(id, true)
        fun operations() = band.received.filter { it.isOf(HuaweiEphemeris.SERVICE, HuaweiEphemeris.OPERATION) }.map { it.tlv().int(0x7F) }

        band.ask()
        runCurrent()
        assertEquals(4, status)
        now += 20_000
        band.ask()
        runCurrent()
        assertEquals(listOf(100_000, 100_000), operations())
        assertEquals(listOf(HuaweiEphemeris.NONE, HuaweiEphemeris.NONE), statuses)

        // The wearer switched it on meanwhile.
        now += 20_000
        predictedAnswer = HuaweiBridgePredicted.Ready(listOf("HW_PGNSS_EXTRA" to extra), now, "20261223060319")
        band.ask()
        runCurrent()
        assertEquals(listOf(100_000, 100_000, 100_000), operations())
        assertEquals(HuaweiEphemeris.READY, status)
    }

    @Test
    fun `while OpenBridge works on it the watch hears soon, and often enough to hold the link, then that it is ready`() = runTest {
        bridgeAnswer = HuaweiBridgeAgnss.Ready(rtcm, now - 60_000)
        predictedAnswer = HuaweiBridgePredicted.Ready(listOf("HW_PGNSS_EXTRA" to extra), now, "20261223060319")
        predictedTakesMillis = 70_000
        wanted = PREDICTED_TAG
        val (band, id) = held()
        store.putSendsEphemeris(id, true)

        band.ask()
        // The first word comes within a few seconds, not after the watch's whole 30 s interval:
        // a GT 4 told nothing for ~20 s of a first build dropped the link.
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals(emptyList<Int?>(), statuses)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf(HuaweiEphemeris.WORKING), statuses)
        // And then at most every 10 s, so the watch is never left silent for its stated 30 s while the build runs.
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(listOf(HuaweiEphemeris.WORKING, HuaweiEphemeris.WORKING), statuses)
        // The 70 s build ends with READY; told it is ready, the watch hears no more of the work.
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(HuaweiEphemeris.READY, statuses.last())
        val told = statuses.size
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(told, statuses.size)
    }

    private companion object {
        const val PREDICTED_TAG = "com.huawei.higeo_dataModule_PGNSSConfig?type=HW_EE/HW_PGNSS_PRED;"
    }
}
