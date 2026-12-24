package tech.mmarca.openwatch.devices.garmin

/**
 * What one link has heard over the FileSync service, beside what the legacy directory listed
 * on it. A watch can speak both: a Fenix 6X lists its monitoring the legacy way and announces
 * over FileSync, and a workout it recorded away from the phone is in no legacy listing. So a
 * link that hears a notice also asks the FileSync service once its legacy pass has ended, and
 * leaves out what the directory already brought.
 */
public class GarminFileSyncNotices {
    private var pending = false

    /** Whether the watch has announced over FileSync on this link at all. */
    public var heard: Boolean = false
        private set

    /** The type and size of every file the legacy directory listed on this link. */
    private val listed = HashSet<Pair<GarminFileType, Long>>()

    /** The notice in [payload], remembered; null when the message is something else. */
    public fun read(payload: ByteArray): GarminFileSyncProtocol.Notice? {
        val notice = GarminFileSyncProtocol.parseNotice(payload) ?: return null
        pending = true
        heard = true
        return notice
    }

    /** Remembers the files of a legacy listing read on this link. */
    public fun listed(entries: List<GarminDirectoryEntry>) {
        entries.mapTo(listed) { it.type to it.fileSize }
    }

    /** Whether the watch announced since this was last asked. */
    public fun takePending(): Boolean = pending.also { pending = false }

    /** What the legacy directory listed here, for [GarminFileSyncTransfer.pull] to leave out. */
    public fun legacyListed(): Set<Pair<GarminFileType, Long>> = listed.toSet()
}
