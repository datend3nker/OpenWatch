package tech.mmarca.openwatch.devices.omron

/**
 * What every Omron monitor on the secure session shares: Omron's company id in an
 * advertisement, its member service, and the service's characteristics. The control channel
 * carries the session's handshake, written with a response and answered by a notification;
 * the data channel carries the sealed memory frames, written without one and answered on the
 * notify channel.
 */
public object OmronGatt {
    /** Omron Healthcare's Bluetooth company id, the key of its manufacturer data. */
    public const val COMPANY_ID: Int = 0x020E

    public const val SERVICE: String = "0000fe4a-0000-1000-8000-00805f9b34fb"
    public const val CONTROL: String = "b305b680-aee7-11e1-a730-0002a5d5c51b"
    public const val DATA_WRITE: String = "db5b55e0-aee7-11e1-965e-0002a5d5c51b"
    public const val DATA_NOTIFY: String = "49123040-aee8-11e1-a74d-0002a5d5c51b"

    /** What the monitor says unasked. Nothing in it is read; the vendor's app listens, so the session does. */
    public const val NOTICE: String = "8858eb40-aee8-11e1-bb67-0002a5d5c51b"

    /** Device Information's firmware and software revisions, which the vendor's app reads before the handshake. */
    public const val FIRMWARE_REVISION: String = "00002a26-0000-1000-8000-00805f9b34fb"
    public const val SOFTWARE_REVISION: String = "00002a28-0000-1000-8000-00805f9b34fb"
    public const val DEVICE_INFORMATION: String = "0000180a-0000-1000-8000-00805f9b34fb"
}

/**
 * One model's memory map: where its stored readings are, and the settings block the session
 * reads the clock from and writes its mirror to. The monitor owns the block at
 * [settingsAddress]; a host writes to the mirror at [mirrorAddress], and the monitor takes
 * the mirror's index region and clock record from there.
 */
public data class OmronModel(
    /** The model's persisted name, a registered device's state is kept under: do not rename. */
    val id: String,
    /** What the Bluetooth name of one starts with. */
    val namePrefixes: List<String>,
    val recordsAddress: Int,
    val recordCount: Int,
    val recordSize: Int,
    /** The most bytes one read or write carries. */
    val blockSize: Int,
    val settingsAddress: Int,
    val mirrorAddress: Int,
    /** The index region at the head of the settings block, the part of the head a host mirrors. */
    val indexSize: Int,
    /** Where the clock record starts in the settings block and in its mirror, and its size. */
    val clockOffset: Int,
    val clockSize: Int,
) {
    public companion object {
        /**
         * HEM-7188T1 and HEM-7183T1, sold as the X2+ Connect and the M2+ Connect: one user, thirty
         * readings of sixteen bytes.
         */
        public val HEM_7188T1: OmronModel = OmronModel(
            id = "HEM-7188T1",
            namePrefixes = listOf("X2+", "M2+"),
            recordsAddress = 0x01C4,
            recordCount = 30,
            recordSize = 0x10,
            blockSize = 0x38,
            settingsAddress = 0x0010,
            mirrorAddress = 0x0054,
            indexSize = 0x18,
            clockOffset = 0x2C,
            clockSize = 0x10,
        )

        private val ALL = listOf(HEM_7188T1)

        /** The model a Bluetooth name belongs to, or null for one this version does not read. */
        public fun named(bluetoothName: String?): OmronModel? =
            bluetoothName?.let { name -> ALL.firstOrNull { model -> model.namePrefixes.any(name::startsWith) } }

        /** The model a stored [id] names. */
        public fun of(id: String?): OmronModel? = ALL.firstOrNull { it.id == id }
    }
}
