package tech.mmarca.openwatch.devices.blestandard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The CSC, Cycling Power and RSC measurements against their specifications' layouts, and the
 * rates a recording reads from their counts: a crank's cadence, a wheel's speed and distance.
 */
class CyclingRunningMeasurementsTest {

    @Test
    fun `a CSC measurement with wheel and crank data`() {
        val measurement = CyclingSpeedCadenceMeasurement.parse(bytes(0x03, 0x10, 0x00, 0x00, 0x00, 0x20, 0x00, 0x05, 0x00, 0x30, 0x00))

        assertEquals(CyclingSpeedCadenceMeasurement(WheelRevolutions(16, 0x20), CrankRevolutions(5, 0x30)), measurement)
    }

    @Test
    fun `a CSC measurement shorter than its flags say is none`() {
        assertNull(CyclingSpeedCadenceMeasurement.parse(bytes(0x01, 0x10, 0x00, 0x00, 0x00, 0x20)))
        assertEquals(CyclingSpeedCadenceMeasurement(null, CrankRevolutions(5, 0x30)), CyclingSpeedCadenceMeasurement.parse(bytes(0x02, 0x05, 0x00, 0x30, 0x00)))
    }

    @Test
    fun `a power measurement's crank data comes after the six bytes of wheel data`() {
        // Flags: wheel (bit 4) and crank (bit 5); 250 W; wheel 1000 revolutions at 0x0400; crank 80 at 0x0800.
        val measurement = CyclingPowerMeasurement.parse(
            bytes(0x30, 0x00, 0xFA, 0x00, 0xE8, 0x03, 0x00, 0x00, 0x00, 0x04, 0x50, 0x00, 0x00, 0x08),
        )

        assertEquals(CyclingPowerMeasurement(250, CrankRevolutions(80, 0x0800)), measurement)
        assertEquals(CyclingPowerMeasurement(100, CrankRevolutions(5, 0x10)), CyclingPowerMeasurement.parse(bytes(0x20, 0x00, 0x64, 0x00, 0x05, 0x00, 0x10, 0x00)))
        assertEquals(-5, CyclingPowerMeasurement.parse(bytes(0x00, 0x00, 0xFB, 0xFF))?.watts)
    }

    @Test
    fun `an RSC measurement's speed is in 1 over 256 metres a second, and a TICKR X counts each fall twice`() {
        val measurement = RunningSpeedCadenceMeasurement.parse(bytes(0x00, 0x00, 0x02, 0x50))!!

        assertEquals(RunningSpeedCadenceMeasurement(2.0, 80), measurement)
        assertEquals(80, measurement.stepsPerMinute("Stryd"))
        assertEquals(40, measurement.stepsPerMinute("TICKR X 1234"))
        assertNull(RunningSpeedCadenceMeasurement.parse(bytes(0x00, 0x00, 0x02)))
    }

    @Test
    fun `a crank's cadence is its revolutions over the time between their last events`() {
        val cadence = CrankCadence()

        assertNull(cadence.add(CrankRevolutions(100, 0)))
        // Two revolutions in one second: 120 a minute.
        assertEquals(120.0, cadence.add(CrankRevolutions(102, 1024))!!, 0.001)
        // No new revolution: the crank stands still.
        assertEquals(0.0, cadence.add(CrankRevolutions(102, 1024))!!, 0.001)
        // The event clock wraps at 64 s.
        assertEquals(60.0, CrankCadence().run { add(CrankRevolutions(1, 0xFE00)); add(CrankRevolutions(2, 0x0200)) }!!, 0.001)
        // A count that goes back is a reset: no cadence from it.
        assertNull(cadence.add(CrankRevolutions(3, 2048)))
    }

    @Test
    fun `a wheel's speed and distance come from its circumference, and a corrupt count adds no distance`() {
        val wheel = WheelTravel()

        assertNull(wheel.add(WheelRevolutions(10, 0), 2.1))
        val step = wheel.add(WheelRevolutions(14, 1024), 2.1)!!
        assertEquals(8.4, step.metresPerSecond, 0.001)
        assertEquals(8.4, step.metres, 0.001)

        val corrupt = wheel.add(WheelRevolutions(1_014, 2048), 2.1)!!
        assertEquals(2_100.0, corrupt.metresPerSecond, 0.001)
        assertEquals(0.0, corrupt.metres, 0.001)
    }

    private fun bytes(vararg value: Int) = ByteArray(value.size) { value[it].toByte() }
}
