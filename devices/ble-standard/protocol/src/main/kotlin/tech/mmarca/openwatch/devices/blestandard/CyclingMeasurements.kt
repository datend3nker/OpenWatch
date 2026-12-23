package tech.mmarca.openwatch.devices.blestandard

/**
 * A wheel's revolutions as a speed sensor counts them: the total since it last reset, and when
 * the last one ended, in 1/1024 s on a clock that wraps every 64 seconds.
 */
public data class WheelRevolutions(public val count: Long, public val eventTime1024: Int)

/** A crank's revolutions, the same way: the total (a uint16, which wraps) and when the last one ended. */
public data class CrankRevolutions(public val count: Long, public val eventTime1024: Int)

/**
 * One CSC Measurement (characteristic 0x2A5B of the Cycling Speed and Cadence Service 0x1816):
 *
 * - Flags (uint8). Bit 0: wheel revolution data present. Bit 1: crank revolution data present.
 * - Cumulative Wheel Revolutions (uint32) and Last Wheel Event Time (uint16, 1/1024 s), when bit 0 is set.
 * - Cumulative Crank Revolutions (uint16) and Last Crank Event Time (uint16, 1/1024 s), when bit 1 is set.
 */
public data class CyclingSpeedCadenceMeasurement(
    public val wheel: WheelRevolutions?,
    public val crank: CrankRevolutions?,
) {
    public companion object {
        /** [value] read whole, or null when it is shorter than its flags say. */
        public fun parse(value: ByteArray): CyclingSpeedCadenceMeasurement? {
            val fields = GattFields(value)
            val flags = fields.uint8() ?: return null
            val wheel = if (flags.hasBit(0)) {
                WheelRevolutions(fields.uint32() ?: return null, fields.uint16() ?: return null)
            } else {
                null
            }
            val crank = if (flags.hasBit(1)) {
                CrankRevolutions((fields.uint16() ?: return null).toLong(), fields.uint16() ?: return null)
            } else {
                null
            }
            return CyclingSpeedCadenceMeasurement(wheel, crank)
        }
    }
}

/**
 * One Cycling Power Measurement (characteristic 0x2A63 of the Cycling Power Service 0x1818), as
 * far as the crank data, which is all a recording reads:
 *
 * - Flags (uint16). Bit 0: pedal power balance present. Bit 2: accumulated torque present.
 *   Bit 4: wheel revolution data present. Bit 5: crank revolution data present.
 * - Instantaneous Power (sint16, watts).
 * - Pedal Power Balance (uint8), Accumulated Torque (uint16), Wheel Revolution Data (uint32 and
 *   uint16), each when its bit is set, skipped.
 * - Crank Revolution Data (uint16 and uint16), when bit 5 is set.
 */
public data class CyclingPowerMeasurement(
    public val watts: Int,
    public val crank: CrankRevolutions?,
) {
    public companion object {
        /** [value] read up to its crank data, or null when it is shorter than that. */
        public fun parse(value: ByteArray): CyclingPowerMeasurement? {
            val fields = GattFields(value)
            val flags = fields.uint16() ?: return null
            val watts = fields.sint16() ?: return null
            if (flags.hasBit(0) && !fields.skip(1)) return null
            if (flags.hasBit(2) && !fields.skip(2)) return null
            if (flags.hasBit(4) && !fields.skip(6)) return null
            val crank = if (flags.hasBit(5)) {
                CrankRevolutions((fields.uint16() ?: return null).toLong(), fields.uint16() ?: return null)
            } else {
                null
            }
            return CyclingPowerMeasurement(watts, crank)
        }
    }
}

/**
 * One RSC Measurement (characteristic 0x2A53 of the Running Speed and Cadence Service 0x1814):
 *
 * - Flags (uint8). Bit 0: stride length present. Bit 1: total distance present. Bit 2: running, else walking.
 * - Instantaneous Speed (uint16, 1/256 m/s).
 * - Instantaneous Cadence (uint8, foot falls a minute).
 * - Stride length and total distance, when their bits are set, not read.
 */
public data class RunningSpeedCadenceMeasurement(
    public val metresPerSecond: Double,
    public val stepsPerMinute: Int,
) {
    /**
     * The cadence as steps a minute from a pod named [bluetoothName]: a Wahoo TICKR X counts each
     * foot's fall twice, so its count is halved.
     */
    public fun stepsPerMinute(bluetoothName: String?): Int =
        if (bluetoothName?.startsWith(DOUBLE_COUNTING_POD) == true) stepsPerMinute / 2 else stepsPerMinute

    public companion object {
        private const val SPEED_UNITS_PER_METRE_PER_SECOND = 256.0
        private const val DOUBLE_COUNTING_POD = "TICKR X"

        /** [value] read up to its cadence, or null when it is shorter than that. */
        public fun parse(value: ByteArray): RunningSpeedCadenceMeasurement? {
            val fields = GattFields(value)
            fields.uint8() ?: return null
            val speed = fields.uint16() ?: return null
            val cadence = fields.uint8() ?: return null
            return RunningSpeedCadenceMeasurement(speed / SPEED_UNITS_PER_METRE_PER_SECOND, cadence)
        }
    }
}
