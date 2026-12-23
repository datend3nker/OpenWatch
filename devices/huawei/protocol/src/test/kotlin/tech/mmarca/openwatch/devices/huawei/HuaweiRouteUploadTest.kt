package tech.mmarca.openwatch.devices.huawei

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A route to follow, as a band's fitness app takes it, and the GPX file it comes from. */
class HuaweiRouteUploadTest {

    /** A walk north from Barcelona's harbour, a point every 11 m, then east: 400 points, climbing 20 m on the way north. */
    private val walk = List(400) { i ->
        if (i < 200) HuaweiTrackPoint(41.37 + i * 0.0001, 2.18, 5.0 + i * 0.1) else HuaweiTrackPoint(41.39, 2.18 + (i - 200) * 0.0001, 25.0)
    }

    private fun ByteArray.le() = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)

    @Test
    fun `a GPX file's first track is read with its heights and name, and a route where there is no track`() {
        val gpx = """
            <?xml version="1.0"?><gpx><metadata><name>File</name></metadata>
            <trk><name><![CDATA[Montjuïc & back]]></name><trkseg>
              <trkpt lat="41.3700" lon="2.1800"><ele>5.5</ele><time>2026-12-20T10:00:00Z</time></trkpt>
              <trkpt lon='2.1801' lat='41.3701'/>
              <trkpt lat="bad" lon="2.18"></trkpt>
            </trkseg></trk>
            <trk><trkseg><trkpt lat="1" lon="1"/></trkseg></trk></gpx>
        """.trimIndent()
        val points = HuaweiGpx.points(gpx)
        assertEquals(2, points.size)
        assertEquals(5.5, points[0].altitude!!, 0.0)
        assertEquals(2.1801, points[1].longitude, 0.0)
        assertNull(points[1].altitude)
        assertEquals("Montjuïc & back", HuaweiGpx.name(gpx))

        val routeOnly = """<gpx><rte><name>Loop</name><rtept lat="1.5" lon="2.5"/><rtept lat="1.6" lon="2.6"/></rte></gpx>"""
        assertEquals(2, HuaweiGpx.points(routeOnly).size)
        assertEquals("Loop", HuaweiGpx.name(routeOnly))
        assertTrue(HuaweiGpx.points("<gpx><wpt lat=\"1\" lon=\"1\"/></gpx>").isEmpty())
    }

    @Test
    fun `a first-version route is its distance and points, thinned to at most the band's number`() {
        val route = HuaweiRouteTrack("Walk", HuaweiRouteUpload.id("Walk"), walk, v2 = false).encode(10)
        val header = route.le()
        assertEquals(0, header.getInt(0))
        // 2.2 km north, then 1.7 km east, on the band's Earth.
        assertEquals(3_884.2, header.getFloat(4).toDouble(), 0.5)
        val kept = header.getInt(8)
        assertTrue(kept in 3..10)
        assertEquals(12 + kept * 40, route.size)
        // The first point is the start (kind 1), at the first coordinates.
        assertEquals(2.18, header.getDouble(12), 1e-9)
        assertEquals(41.37, header.getDouble(20), 1e-9)
        assertEquals(1, route[12 + 34].toInt())
    }

    @Test
    fun `a second-version route has its header, each point's height and the height profile`() {
        val route = HuaweiRouteTrack("Walk", HuaweiRouteUpload.id("Walk"), walk, v2 = true).encode(200)
        val header = route.le()
        assertEquals(-1, header.getInt(0))
        assertEquals(2, header.getInt(4))
        val kept = header.getInt(16)
        assertEquals(0x108 + kept * 0x38 + 3384, route.size)
        assertEquals(HuaweiRouteUpload.id("Walk").take(36), String(route, 20, 36))
        assertEquals("Walk", String(route, 56, 4))
        // The first point's height, and the profile's last step at the route's end height, in decimetres.
        assertEquals(5, header.getInt(0x108 + 36))
        assertEquals(250, header.getInt(route.size - 40))
    }

    @Test
    fun `a route too short or not starting on the Earth is nothing, and a short one does not overrun`() {
        assertTrue(HuaweiRouteTrack("x", "x", walk.take(1), v2 = true).encode(200).isEmpty())
        assertTrue(HuaweiRouteTrack("x", "x", listOf(HuaweiTrackPoint(0.0, 2.0), HuaweiTrackPoint(41.0, 2.0)), v2 = true).encode(200).isEmpty())
        val three = listOf(HuaweiTrackPoint(41.37, 2.18, 1.0), HuaweiTrackPoint(41.371, 2.18, 2.0), HuaweiTrackPoint(41.372, 2.18, 3.0))
        val short = HuaweiRouteTrack("x", "x", three, v2 = true).encode(200)
        assertEquals(0x108 + short.le().getInt(16) * 0x38 + 3384, short.size)
    }

    @Test
    fun `the offer names the route, and the band's answers read`() {
        val offer = HuaweiP2PSubMessage.decode(HuaweiRouteUpload.offer("Walk", 7))!!
        assertEquals(5, offer.type)
        assertEquals("Walk", HuaweiTlv.parse(offer.body).string(0x05))

        fun answer(type: Int, vararg ints: Int) =
            HuaweiP2PSubMessage.encode(type, 1, ByteBuffer.allocate(ints.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { ints.forEach { putInt(it) } }.array())
        assertEquals(300, HuaweiRouteUpload.pointsTaken(answer(5, 1, 300)))
        assertNull(HuaweiRouteUpload.pointsTaken(answer(5, 0, 300)))
        assertTrue(HuaweiRouteUpload.filed(answer(6, 1)))
        assertFalse(HuaweiRouteUpload.filed(answer(6, 0)))
        assertEquals("byte.bin", HuaweiRouteUpload.file(ByteArray(4), 2).name)
    }
}
