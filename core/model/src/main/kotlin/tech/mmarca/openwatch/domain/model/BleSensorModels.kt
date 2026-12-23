package tech.mmarca.openwatch.domain.model

import java.time.Instant

/**
 * What a registered Bluetooth device is, by its persisted name. An open set: a device family
 * names the kinds it pairs (a blood pressure monitor, a glucose meter) in its own module, and
 * these are the ones the app's own screens know. A [SENSOR] streams live GATT values and owns
 * capabilities. A [WATCH] holds FIT files pulled over GFDI. A [BIKE_COMPUTER] does both. A
 * [SCALE] takes no connection: it broadcasts each weigh-in, or hands it over when it connects,
 * and its family listens. What a device can do is its family's to say; the live role keys off a
 * non-empty [BleSensorDevice.capabilities].
 */
class BleDeviceKind(
    /** Persisted form, so a rename cannot orphan stored devices. */
    val storageName: String,
) {
    init {
        require(storageName.isNotBlank()) { "a kind has a name" }
    }

    override fun equals(other: Any?): Boolean = other is BleDeviceKind && other.storageName == storageName

    override fun hashCode(): Int = storageName.hashCode()

    override fun toString(): String = storageName

    companion object {
        val SENSOR = BleDeviceKind("SENSOR")
        val WATCH = BleDeviceKind("WATCH")
        val BIKE_COMPUTER = BleDeviceKind("BIKE_COMPUTER")
        val SCALE = BleDeviceKind("SCALE")

        /** The kinds there were before a family could name its own: what the JSON registry of before can hold. */
        val BuiltIn: List<BleDeviceKind> = listOf(SENSOR, WATCH, BIKE_COMPUTER, SCALE)

        /** The kind stored as [value]: any name a family gave, or null for a blank one. */
        fun fromStorage(value: String): BleDeviceKind? = value.takeIf { it.isNotBlank() }?.let(::BleDeviceKind)
    }
}

/**
 * Which family owns a device, by its persisted name: the family's id, its key in the
 * `DeviceFamily` map. An open set, as kinds are: a new family names itself in its own module.
 * Garmin speaks GFDI; WearOS talks to the OpenWatch watch app; Xiaomi listens to the S400
 * scale's broadcasts. Null for a sensor, and for a Garmin watch stored before this field existed.
 */
class DeviceIntegration(val storageName: String) {
    init {
        require(storageName.isNotBlank()) { "a family has a name" }
    }

    override fun equals(other: Any?): Boolean = other is DeviceIntegration && other.storageName == storageName

    override fun hashCode(): Int = storageName.hashCode()

    override fun toString(): String = storageName

    companion object {
        val GARMIN = DeviceIntegration("GARMIN")
        val WEAROS = DeviceIntegration("WEAROS")
        val XIAOMI = DeviceIntegration("XIAOMI")

        /** The families there were before a family could name itself: what the JSON registry of before can hold. */
        val BuiltIn: List<DeviceIntegration> = listOf(GARMIN, WEAROS, XIAOMI)

        /** The family stored as [value]: any family's name, or null for a blank one. */
        fun fromStorage(value: String): DeviceIntegration? = value.takeIf { it.isNotBlank() }?.let(::DeviceIntegration)
    }
}

enum class BleSensorCapability {
    HEART_RATE,
    CYCLING_CADENCE,
    CYCLING_POWER,
    CYCLING_SPEED_DISTANCE,
    RUNNING_SPEED_CADENCE,
}

enum class BleConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
}

data class BleSensorDevice(
    val id: String,
    val displayName: String,
    val address: String,
    val bluetoothName: String?,
    val capabilities: Set<BleSensorCapability>,
    val enabled: Boolean,
    val wheelCircumferenceMm: Int?,
    val batteryPercent: Int? = null,
    val batteryUpdatedAt: Instant? = null,
    val addedAt: Instant,
    /** Defaulted so devices stored before this field existed keep their meaning. */
    val kind: BleDeviceKind = BleDeviceKind.SENSOR,
    /** The owning integration for a watch; its family decides what that means (Garmin reads null as its own). */
    val integration: DeviceIntegration? = null,
    /** When recorded files were last pulled. Null for a sensor or a never-synced watch. */
    val lastSyncedAt: Instant? = null,
    /**
     * What the device adds to its records' ids and its rows' keys, so two devices of one family
     * keep apart. Empty for a family's first device, whose ids were there before salts were.
     */
    val idSalt: String = "",
) {
    /** Literally a watch, not a bike computer, so an Edge never gets watch-only UI. */
    val isWatch: Boolean
        get() = kind == BleDeviceKind.WATCH

    /** A Garmin Edge: a GFDI sync device that is also a candidate live sensor. */
    val isBikeComputer: Boolean
        get() = kind == BleDeviceKind.BIKE_COMPUTER

    /**
     * Can hold live capabilities and join a recording: a sensor, a bike
     * computer, or a watch the user also added through the Sensors path.
     * A sync-only watch registers with no capabilities.
     */
    val isLiveSensorCapable: Boolean
        get() = kind == BleDeviceKind.SENSOR ||
            kind == BleDeviceKind.BIKE_COMPUTER ||
            (kind == BleDeviceKind.WATCH && capabilities.isNotEmpty())

    fun normalized(): BleSensorDevice =
        copy(
            displayName = displayName.trim().ifBlank { bluetoothName.orEmpty().ifBlank { address } },
            wheelCircumferenceMm = wheelCircumferenceMm?.coerceIn(
                MinWheelCircumferenceMm,
                MaxWheelCircumferenceMm,
            ),
            batteryPercent = batteryPercent?.coerceIn(0, 100),
        )

    companion object {
        const val DefaultWheelCircumferenceMm = 2_100

        /** Below a 12-inch kids' wheel (about 940 mm), so users can calibrate small wheels. */
        const val MinWheelCircumferenceMm = 500
        const val MaxWheelCircumferenceMm = 3_000
    }
}

data class BleDeviceConnectionStatus(
    val deviceId: String,
    val displayName: String,
    val address: String,
    val status: BleConnectionStatus,
    val capabilities: Set<BleSensorCapability>,
    val batteryPercent: Int? = null,
)

data class BleRecordingMetrics(
    val heartRateBpm: Long? = null,
    val cyclingCadenceRpm: Long? = null,
    val powerWatts: Double? = null,
    val cyclingSpeedMetersPerSecond: Double? = null,
    /** Wheel distance since the speed sensor connected. Starts again at 0 after a reconnect. */
    val cyclingDistanceMeters: Double? = null,
    val runningSpeedMetersPerSecond: Double? = null,
    val runningCadenceRpm: Long? = null,
    val heartRateNoSignal: Boolean = false,
    val deviceStatuses: List<BleDeviceConnectionStatus> = emptyList(),
)

data class BleHeartRateSample(
    val time: Instant,
    val beatsPerMinute: Long,
)

data class BlePowerSample(
    val time: Instant,
    val watts: Double,
)

data class BleCyclingCadenceSample(
    val time: Instant,
    val rpm: Long,
)

data class BleSpeedSample(
    val time: Instant,
    val metersPerSecond: Double,
    val isRunning: Boolean,
)

data class BleStepsCadenceSample(
    val time: Instant,
    val stepsPerMinute: Long,
)

data class BleRecordingSampleBuffer(
    val heartRateSamples: List<BleHeartRateSample> = emptyList(),
    val powerSamples: List<BlePowerSample> = emptyList(),
    val cyclingCadenceSamples: List<BleCyclingCadenceSample> = emptyList(),
    val speedSamples: List<BleSpeedSample> = emptyList(),
    val stepsCadenceSamples: List<BleStepsCadenceSample> = emptyList(),
) {
    fun isEmpty(): Boolean =
        heartRateSamples.isEmpty() &&
            powerSamples.isEmpty() &&
            cyclingCadenceSamples.isEmpty() &&
            speedSamples.isEmpty() &&
            stepsCadenceSamples.isEmpty()

    /**
     * The span the samples cover, or null. The session must contain it:
     * Health Connect stacks out-of-bounds samples onto the closing instant.
     */
    fun firstSampleTime(): Instant? = sampleTimes().minOrNull()

    /** Every series without the samples taken before [start]. */
    fun from(start: Instant): BleRecordingSampleBuffer = copy(
        heartRateSamples = heartRateSamples.filterNot { it.time.isBefore(start) },
        powerSamples = powerSamples.filterNot { it.time.isBefore(start) },
        cyclingCadenceSamples = cyclingCadenceSamples.filterNot { it.time.isBefore(start) },
        speedSamples = speedSamples.filterNot { it.time.isBefore(start) },
        stepsCadenceSamples = stepsCadenceSamples.filterNot { it.time.isBefore(start) },
    )

    fun lastSampleTime(): Instant? = sampleTimes().maxOrNull()

    private fun sampleTimes(): List<Instant> =
        heartRateSamples.map { it.time } +
            powerSamples.map { it.time } +
            cyclingCadenceSamples.map { it.time } +
            speedSamples.map { it.time } +
            stepsCadenceSamples.map { it.time }

    fun averageHeartRateBpm(): Long? =
        heartRateSamples.takeIf { it.isNotEmpty() }?.map { it.beatsPerMinute }?.average()?.toLong()

    fun averagePowerWatts(): Double? =
        powerSamples.takeIf { it.isNotEmpty() }?.map { it.watts }?.average()

    fun withHeartRateSample(time: Instant, bpm: Long): BleRecordingSampleBuffer =
        copy(heartRateSamples = heartRateSamples + BleHeartRateSample(time, bpm))

    fun withPowerSample(time: Instant, watts: Double): BleRecordingSampleBuffer =
        copy(powerSamples = powerSamples + BlePowerSample(time, watts))

    fun withCyclingCadenceSample(time: Instant, rpm: Long): BleRecordingSampleBuffer =
        copy(cyclingCadenceSamples = cyclingCadenceSamples + BleCyclingCadenceSample(time, rpm))

    fun withSpeedSample(time: Instant, metersPerSecond: Double, isRunning: Boolean): BleRecordingSampleBuffer =
        copy(speedSamples = speedSamples + BleSpeedSample(time, metersPerSecond, isRunning))

    fun withStepsCadenceSample(time: Instant, stepsPerMinute: Long): BleRecordingSampleBuffer =
        copy(stepsCadenceSamples = stepsCadenceSamples + BleStepsCadenceSample(time, stepsPerMinute))

    fun trimmed(maxSamplesPerSeries: Int = MaxSamplesPerSeries): BleRecordingSampleBuffer =
        copy(
            heartRateSamples = heartRateSamples.takeLast(maxSamplesPerSeries),
            powerSamples = powerSamples.takeLast(maxSamplesPerSeries),
            cyclingCadenceSamples = cyclingCadenceSamples.takeLast(maxSamplesPerSeries),
            speedSamples = speedSamples.takeLast(maxSamplesPerSeries),
            stepsCadenceSamples = stepsCadenceSamples.takeLast(maxSamplesPerSeries),
        )

    companion object {
        // About 6 hours at 1 Hz; a safety cap when finishing a recording.
        const val MaxSamplesPerSeries = 21_600
    }
}

data class BleDiscoveredDevice(
    val address: String,
    val name: String?,
    val rssi: Int?,
    val suggestedCapabilities: Set<BleSensorCapability>,
    /**
     * The advertisement carried a member service a classifier recognised:
     * a file-sync watch to onboard. The advertised service, not a GATT UUID,
     * which no advertisement carries.
     */
    val advertisesSyncService: Boolean = false,
    /**
     * Bonded devices only: the Classic service UUIDs the bond's SDP record
     * lists, lowercase. An app listening on the device shows up here.
     */
    val classicServiceUuids: Set<String> = emptySet(),
    /**
     * The 128-bit service UUIDs its advertisements carried, lowercase, gathered over the scan:
     * what a family that pairs by a standard profile reads. Empty for a bond that did not
     * advertise.
     */
    val advertisedServiceUuids: Set<String> = emptySet(),
    /**
     * The manufacturer data of its advertisements, by Bluetooth company id, each as lowercase
     * hex without the id: the latest seen of each company, since a device changes it as its
     * state changes (a monitor that enters pairing mode says so here).
     */
    val manufacturerData: Map<Int, String> = emptyMap(),
    /**
     * Found by a Classic (BR/EDR) inquiry, not bonded yet: a watch a family reaches over
     * Classic Bluetooth, which may advertise nothing over BLE (a Huawei band in pairing mode).
     */
    val foundOverClassic: Boolean = false,
)
