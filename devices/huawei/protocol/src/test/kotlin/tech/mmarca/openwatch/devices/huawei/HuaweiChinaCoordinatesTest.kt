package tech.mmarca.openwatch.devices.huawei

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** China's map datum, GCJ-02, and its way back to WGS-84. */
class HuaweiChinaCoordinatesTest {

    @Test
    fun `a position in Beijing moves by the datum's offset, and comes back to within a centimetre`() {
        // The datum's published example: Tiananmen in WGS-84 and in GCJ-02.
        val (gcjLatitude, gcjLongitude) = HuaweiChinaCoordinates.toGcj02(39.915, 116.404)
        assertEquals(39.91640428150164, gcjLatitude, 1e-9)
        assertEquals(116.41024449916938, gcjLongitude, 1e-9)

        val (latitude, longitude) = HuaweiChinaCoordinates.toWgs84(gcjLatitude, gcjLongitude)
        assertEquals(39.915, latitude, 1e-7)
        assertEquals(116.404, longitude, 1e-7)
    }

    @Test
    fun `outside China a position stays where it is, and a route point keeps its time, altitude and pause`() {
        assertEquals(59.437 to 24.7536, HuaweiChinaCoordinates.toWgs84(59.437, 24.7536))
        assertTrue(HuaweiChinaCoordinates.outOfChina(40.4168, -3.7038))

        val point = HuaweiChinaCoordinates.toWgs84(HuaweiRoutePoint(1_766_000_000, 31.2304, 121.4737, 12.0, paused = true))
        assertEquals(1_766_000_000, point.epochSecond)
        assertEquals(12.0, point.altitudeMeters!!, 0.0)
        assertTrue(point.paused)
        // In Shanghai too the datum lies some hundreds of metres off.
        assertTrue(kotlin.math.abs(point.longitude - 121.4737) > 0.003)
    }
}
