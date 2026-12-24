package tech.mmarca.openwatch.devices.huawei

/** Builds stress files as a band writes them, for tests: a version-3 header and a 66-byte record a reading. */
public object StressFiles {
    public fun file(readings: List<HuaweiStressReading>, version: Int = 3): ByteArray {
        val records = readings.map { reading ->
            val record = ByteArray(66)
            put(record, 0, reading.startEpochSecond.toInt())
            put(record, 4, reading.endEpochSecond.toInt())
            put(record, 8, 1)
            record[12] = reading.score.toByte()
            record[13] = reading.level.toByte()
            reading.features.forEachIndexed { index, figure -> put(record, 18 + index * 4, figure.toRawBits()) }
            record
        }
        val header = ByteArray(48)
        val size = 48L + records.size * 66
        for (index in 0 until 8) header[index] = (size shr (8 * (7 - index))).toByte()
        header[10] = (version shr 8).toByte()
        header[11] = version.toByte()
        return records.fold(header) { file, record -> file + record }
    }

    private fun put(into: ByteArray, at: Int, value: Int) {
        for (index in 0 until 4) into[at + index] = (value shr (8 * (3 - index))).toByte()
    }
}
