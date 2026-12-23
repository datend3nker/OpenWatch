package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.core.security.testSeal
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceRegistry
import tech.mmarca.openwatch.data.repository.contract.FakeDeviceStateRepository
import tech.mmarca.openwatch.devices.core.pairing.FakeWatchPairing
import tech.mmarca.openwatch.devices.core.pairing.WatchBondResult
import tech.mmarca.openwatch.domain.model.BleDiscoveredDevice

/** A GPX route sent to a simulated watch with a GPS, whose fitness app takes it as the vendor's app sends it. */
class HuaweiRouteServiceTest {

    private val registry = FakeDeviceRegistry()
    private val store = HuaweiStore(FakeDeviceStateRepository(), testSeal())
    private val radio = FakeHuaweiRadio()
    private val sessions = HuaweiSessions(radio, store, HuaweiHeldLinks())
    private val service = HuaweiRouteService(registry, store, sessions)

    /** The Band 11's abilities with the route's (bit 70) and its second version's (bit 216). */
    private val withRoutes = Band11.EXPAND.copyOf().also {
        it[8] = (it[8].toInt() or 0x40).toByte()
        it[27] = (it[27].toInt() or 0x01).toByte()
    }

    /** The fitness app's answers: whether it takes a route, and whether it filed it. */
    private var takes = true
    private var offered: String? = null
    private lateinit var uploads: FakeUploads

    private val gpx = buildString {
        append("<gpx><trk><name>Harbour walk</name><trkseg>")
        for (i in 0 until 300) append("<trkpt lat=\"${41.37 + i * 0.0001}\" lon=\"2.18\"><ele>${5 + i / 10}</ele></trkpt>")
        append("</trkseg></trk></gpx>")
    }

    private fun answer(type: Int, vararg ints: Int) =
        HuaweiP2PSubMessage.encode(type, 9, ByteBuffer.allocate(ints.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { ints.forEach { putInt(it) } }.array())

    private suspend fun paired(abilities: ByteArray = withRoutes): String {
        radio.configure = { band ->
            band.commands[0x01 to 0x37] = { huaweiTlv { bytes(0x01, abilities) } }
            fun fitness(data: ByteArray) = huaweiTlv {
                byte(0x01, HuaweiP2P.DATA)
                short(0x02, 40)
                string(0x03, HuaweiRouteUpload.BAND_APP)
                string(0x04, HuaweiRouteUpload.MODULE)
                string(0x05, HuaweiRouteUpload.BAND_FINGERPRINT)
                string(0x06, HuaweiRouteUpload.LOCAL_FINGERPRINT)
                bytes(0x07, data)
            }
            uploads = band.takeFiles(onTaken = { band.push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, fitness(answer(6, 1))) })
            band.commands[HuaweiP2P.SERVICE to HuaweiP2P.COMMAND] = { asked ->
                val message = HuaweiP2P.parse(asked)!!
                if (message.destination == HuaweiRouteUpload.BAND_APP && message.command == HuaweiP2P.DATA) {
                    val offer = HuaweiP2PSubMessage.decode(message.data!!)!!
                    offered = HuaweiTlv.parse(offer.body).string(0x05)
                    band.push(HuaweiP2P.SERVICE, HuaweiP2P.COMMAND, fitness(if (takes) answer(5, 1, 300) else answer(5, 0)))
                }
                null
            }
        }
        val onboard = OnboardHuaweiWatchUseCase(
            registry, store, sessions, radio, FakeWatchPairing().apply { bondResult = WatchBondResult.ALREADY_BONDED },
            { Instant.EPOCH }, { ZoneId.of("UTC") }, "Pixel",
        )
        val found = BleDiscoveredDevice("64:79:24:8A:A3:F7", "HUAWEI Band 11-3F7", null, emptySet(), classicServiceUuids = setOf(HuaweiWatches.SERIAL_SERVICE))
        return (onboard(found, "Band") as HuaweiOnboardOutcome.Succeeded).device.id
    }

    @Test
    fun `a route is offered by its name and sent as a file to the watch's fitness app, which files it`() = runTest {
        val id = paired()
        assertTrue(service.available(id))

        assertEquals(HuaweiRouteSend.SENT, service.send(id, gpx, "Route"))

        assertEquals("Harbour walk", offered)
        val info = uploads.infos.single()
        assertEquals("byte.bin", info.string(0x01))
        assertEquals(HuaweiRouteUpload.BAND_APP, info.string(0x09))
        // The file is the route in a sub-message of its own: the second version, with heights.
        val route = HuaweiP2PSubMessage.decode(uploads.files.getValue("byte.bin"))!!
        assertEquals(6, route.type)
        assertEquals(2, ByteBuffer.wrap(route.body).order(ByteOrder.LITTLE_ENDIAN).getInt(4))
    }

    @Test
    fun `a watch that declines the route gets no file, and a file with no route is not offered`() = runTest {
        val id = paired()
        takes = false

        assertEquals(HuaweiRouteSend.REFUSED, service.send(id, gpx, "Route"))
        assertTrue(uploads.infos.isEmpty())

        offered = null
        assertEquals(HuaweiRouteSend.NOT_A_ROUTE, service.send(id, "<gpx><wpt lat=\"1\" lon=\"1\"/></gpx>", "Route"))
        assertEquals(null, offered)
    }

    @Test
    fun `a band without a GPS takes no routes`() = runTest {
        assertFalse(service.available(paired(abilities = Band11.EXPAND)))
    }
}
