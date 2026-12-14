package tech.mmarca.openwatch.devices.garmin

/**
 * A sync's listing passes. The watch may announce data while a pass is running: after a
 * workout it recorded away from the phone, seconds into the link. The listing already read may
 * not hold that file, so the sync lists once more when the pass ends, and never over a
 * transfer in flight.
 *
 * It also remembers what earlier passes queued, so a second listing fetches no file twice: the
 * set of keys a session starts with is from before it, and a file with no key has none at all.
 */
internal class GarminListingPasses(
    /** The most extra passes one sync makes. A watch that announces after every listing must not loop it. */
    private val maxExtraPasses: Int = 2,
) {
    private val queued = HashSet<String>()
    private var extraPasses = 0

    /** Whether the watch announced data during the pass that is running. */
    var announcedDuringPass: Boolean = false
        private set

    /** The entries of a listing that [held] does not hold and no earlier pass queued. They count as queued from here. */
    fun fresh(entries: List<GarminDirectoryEntry>, held: Set<String>): List<GarminDirectoryEntry> =
        entries.filter { entry ->
            val key = entry.dedupKey
            (key == null || key !in held) && queued.add(entry.passKey)
        }

    /** Counts [entry] as queued. False when a pass already did. */
    fun queue(entry: GarminDirectoryEntry): Boolean = queued.add(entry.passKey)

    /** The watch announced data while a pass was listing or downloading. */
    fun announced() {
        announcedDuringPass = true
    }

    /** Whether the pass that just ended is followed by another. Clears the announcement either way. */
    fun takeExtraPass(): Boolean {
        if (!announcedDuringPass) return false
        announcedDuringPass = false
        if (extraPasses >= maxExtraPasses) return false
        extraPasses += 1
        return true
    }

    /** What tells one listed file from another inside a session; the flags change when a file is archived. */
    private val GarminDirectoryEntry.passKey: String
        get() = "${type.dataType}/${type.subType}/$fileIndex/$fileNumber/$fileSize/${fileDate?.epochSecond}"
}
