package tech.mmarca.openwatch.devices.huawei

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A workout's route file: steps in metres from a start in degrees. */
class HuaweiRouteFileTest {

    private val start = 1_766_050_000L

    @Test
    fun `each step adds its seconds and metres to the point before, and carries its altitude`() {
        val file = huaweiRouteFile(
            start,
            latitude = 40.4168,
            longitude = -3.7038,
            steps = listOf(
                FakeRouteStep(1, east = 0f, north = 0f, altitude = 650),
                FakeRouteStep(5, east = 100f, north = 0f, altitude = 651),
                FakeRouteStep(5, east = 0f, north = 100f, altitude = 655, paused = true),
            ),
        )

        val points = HuaweiRouteFile.parse(file)

        assertEquals(listOf(start + 1, start + 6, start + 11), points.map { it.epochSecond })
        assertEquals(40.4168, points[0].latitude, 1e-9)
        assertEquals(-3.7038, points[0].longitude, 1e-9)
        assertEquals(100.0, metres(points[0], points[1]), 0.5)
        assertEquals(points[0].latitude, points[1].latitude, 1e-9)
        assertEquals(100.0, metres(points[1], points[2]), 0.5)
        assertEquals(points[1].longitude, points[2].longitude, 1e-9)
        assertEquals(listOf(650.0, 651.0, 655.0), points.map { it.altitudeMeters })
        assertEquals(listOf(false, false, true), points.map { it.paused })
    }

    @Test
    fun `a file whose points carry no altitude gives none`() {
        val file = huaweiRouteFile(start, 51.5, -0.12, listOf(FakeRouteStep(1, 10f, 10f), FakeRouteStep(1, 10f, 10f)), withAltitude = false)

        val points = HuaweiRouteFile.parse(file)

        assertEquals(2, points.size)
        assertTrue(points.all { it.altitudeMeters == null })
    }

    @Test
    fun `a point off the globe is left out, and a file too short for its header has none`() {
        val file = huaweiRouteFile(start, 89.99, 0.0, listOf(FakeRouteStep(1, 0f, 0f), FakeRouteStep(1, 0f, 50_000f)))

        val points = HuaweiRouteFile.parse(file)

        assertEquals(1, points.size)
        assertFalse(points.any { it.latitude > 90 })
        assertTrue(HuaweiRouteFile.parse(file.copyOf(40)).isEmpty())
        assertTrue(HuaweiRouteFile.parse(ByteArray(0)).isEmpty())
        assertNull(HuaweiRouteFile.parse(file.copyOf(69)).firstOrNull())
    }

    /** The great-circle distance between two points, in metres. */
    private fun metres(a: HuaweiRoutePoint, b: HuaweiRoutePoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val h = sin((lat2 - lat1) / 2).pow(2) + cos(lat1) * cos(lat2) * sin(Math.toRadians(b.longitude - a.longitude) / 2).pow(2)
        return 2 * 6_371_000.0 * asin(sqrt(h))
    }
}
