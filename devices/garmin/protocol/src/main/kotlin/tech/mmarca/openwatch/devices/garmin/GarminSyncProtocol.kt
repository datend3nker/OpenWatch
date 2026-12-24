package tech.mmarca.openwatch.devices.garmin

/** Which listing protocol a watch has proven. Remembered per device by [GarminDeviceStateStore]. */
public enum class GarminSyncProtocol {
    /** Not proven yet. An empty legacy listing probes FileSync again next time. */
    UNKNOWN,

    /**
     * The legacy 16-byte directory listed records. FileSync is not probed on an empty listing,
     * and is asked only on a link where the watch announces over it.
     */
    LEGACY,

    /** The protobuf FileSyncService answered a listing. Every sync asks it, after the legacy directory. */
    FILE_SYNC,
}
