package tech.mmarca.openwatch.devices.garmin

/** One downloaded file and the directory entry it came from. */
public class GarminDownloadedFile(
    public val entry: GarminDirectoryEntry,
    public val bytes: ByteArray,
)

/** Progress of a running sync, for the UI. */
public data class GarminSyncProgress(
    val phase: GarminSyncPhase,
    val filesTotal: Int = 0,
    val filesDone: Int = 0,
    val currentFile: String? = null,
)

public enum class GarminSyncPhase { HANDSHAKE, LISTING, DOWNLOADING, COMPLETE, FAILED }

/** The messages that move a file sync on. A sealed sync ignores them. */
internal val GarminInboundMessage.drivesFileSync: Boolean
    get() = this is GarminDownloadRequestStatus ||
        this is GarminFileTransferData ||
        this is GarminSynchronization ||
        this is GarminFileAvailable
